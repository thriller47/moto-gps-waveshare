#!/usr/bin/env python3
"""Compare greedy vs Viterbi on identical V9-B emissions; never tune on challenge."""
import argparse
import json
from pathlib import Path
import time

from v9_bio import viterbi


def compare(model, rows, tokenizer):
    import torch
    from motonlu_v9 import encode, collate, INTENTS, BIO, PREFERENCES
    from evaluate_v9 import decode_bio, metrics
    from evaluate_v9d3 import paired

    greedy, constrained = [], []
    changed_paths = 0
    elapsed = 0.
    model.eval()
    with torch.inference_mode():
        for start in range(0,len(rows),8):
            chunk = rows[start:start+8]
            data = [encode(row,tokenizer) for row in chunk]
            batch = collate(data,tokenizer.pad_token_id)
            i,e,p = model(batch['input_ids'],batch['attention_mask'])
            if not all(torch.isfinite(x).all().item() for x in (i,e,p)):
                raise ValueError('Nonfinite predictions')
            for j,(row,enc) in enumerate(zip(chunk,data)):
                offsets = enc['offsets']
                logits = e[j,:len(offsets)]
                raw = [BIO[k] for k in logits.argmax(-1).tolist()]
                values = logits.tolist()
                t0 = time.perf_counter()
                path = viterbi(values,offsets,BIO)
                elapsed += time.perf_counter()-t0
                changed_paths += int(any(a<b and x!=y for (a,b),x,y in zip(offsets,raw,path)))
                common = dict(id=row['id'],intent=INTENTS[int(i[j].argmax())],
                              preferences=[name for name,logit in zip(PREFERENCES,p[j]) if float(logit)>=0])
                for target,labels in ((greedy,raw),(constrained,path)):
                    entities,issues = decode_bio(row['text'],offsets,labels)
                    if target is constrained and issues:
                        raise ValueError('Viterbi emitted illegal BIO: '+row['id'])
                    target.append(dict(common,entities=entities,bio_issues=issues))
    a,b = (metrics(rows,pred,INTENTS) for pred in (greedy,constrained))
    if a['confusion']!=b['confusion'] or a['preference_counts']!=b['preference_counts']:
        raise ValueError('Non-entity outputs changed')
    return dict(greedy=a,viterbi=b,paired=paired(a,b),changed_real_token_paths=changed_paths,
                decoder_seconds=elapsed)


def main():
    import torch
    from transformers import AutoConfig, AutoModel, AutoTokenizer
    from build_unified_v9 import convert,load,require,output
    from evaluate_v9d3 import CHECKPOINTS,LEGACY,legacy_groups
    from motonlu_v9 import UnifiedNLU
    from preflight_motonlu_v9 import architecture,file_hash,FILES,V72_CHECKPOINT
    from train_motonlu_v9 import VALIDATION_SHA,INITIAL_HEAD_SHA

    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--work',type=Path,required=True)
    p.add_argument('--threads',type=int,default=6)
    p.add_argument('--reduced12k',action='store_true')
    a=p.parse_args()
    require(a.threads>=1,'Invalid threads')
    torch.set_num_threads(a.threads)
    work=a.work
    from v9f5_candidate import CHECKPOINT_12K, TRAIN_12K, DIRECTORY, verify
    path=work/(DIRECTORY if a.reduced12k else 'train-v9d2-B')
    expected=CHECKPOINT_12K if a.reduced12k else CHECKPOINTS['B']
    report=json.loads((path/'training-report.json').read_text(encoding='utf-8'))
    meta=json.loads((path/'metadata.json').read_text(encoding='utf-8'))
    require(report['metadata']==meta and report['variant']==meta['variant']=='B','Report metadata mismatch')
    require(meta['data_sha256']=={'train.jsonl':TRAIN_12K if a.reduced12k else FILES['train.jsonl'][0],'validation.jsonl':VALIDATION_SHA}
            and meta['initial_head_sha256']==INITIAL_HEAD_SHA and meta['epochs']==3
            and meta['source_checkpoint']==V72_CHECKPOINT and meta['experiment']==('v9f4-reduced' if a.reduced12k else 'v9d2-expanded-authored'),
            'Training provenance mismatch')
    require(report['best_epoch']==(2 if a.reduced12k else 3) and report['best_checkpoint_sha256']==expected
            and file_hash(path/'best.pt')==expected,'Frozen B checkpoint mismatch')
    if a.reduced12k: verify(path,report,meta,file_hash)
    val=load((work/'validation-v9d1'/'validation.jsonl').read_bytes(),VALIDATION_SHA)
    legacy=load((work/'candidate-v9b'/'legacy_benchmarks.jsonl').read_bytes(),LEGACY)
    positives,negatives=legacy_groups(legacy,convert)
    require(len(val)==195 and len(legacy)==6349 and sum(map(len,positives.values()))==5279
            and sum(map(len,negatives.values()))==1070,'Unexpected suite count')
    tokenizer=AutoTokenizer.from_pretrained(path/'tokenizer',use_fast=True,local_files_only=True)
    require(tokenizer.is_fast,'Expected fast tokenizer')
    encoder=AutoModel.from_config(AutoConfig.from_pretrained(path/'encoder_config',local_files_only=True),
                                  attn_implementation='eager')
    require(architecture(encoder,tokenizer,[])==meta['architecture'],'Encoder architecture mismatch')
    model=UnifiedNLU(encoder)
    model.load_state_dict(torch.load(path/'best.pt',map_location='cpu',weights_only=True),strict=True)
    results={}
    for name,rows in {'selection_replay':val,**positives}.items():
        result=compare(model,rows,tokenizer)
        if name=='selection_replay':
            require(result['greedy']==report['validation'],'Greedy selection replay differs')
        results[name]=result
        print(json.dumps(dict(suite=name,count=len(rows),greedy=result['greedy']['known_full_exact'],
                              viterbi=result['viterbi']['known_full_exact'],paired=result['paired'])),flush=True)
    payload=dict(checkpoint_sha256=expected,validation_count=len(val),legacy_positive=5279,
                 suites=results,
                 note='Identical emissions. Only BIO path changes. Timings are local Python decoder measurements, not Android latency. No challenge, historical negatives, policy or training.')
    # Timings vary across runs; keep separate from immutable semantic results.
    timings={name:result.pop('decoder_seconds') for name,result in results.items()}
    dest=work/('evaluation-v9f5-12k' if a.reduced12k else 'evaluation-v9e1'); dest.mkdir(parents=True,exist_ok=True)
    output(dest/'report.json',(json.dumps(payload,ensure_ascii=False,indent=2)+'\n').encode())
    print(json.dumps(dict(report=str(dest/'report.json'),decoder_seconds=timings,pass_=True),indent=2))


if __name__=='__main__': main()
