#!/usr/bin/env python3
"""Read-only A/B evaluation of frozen V9d2 checkpoints, without policy or tuning."""
import argparse
from collections import Counter, defaultdict
import gc
import json
from pathlib import Path

CHECKPOINTS = {
    'A': '326fd73cf8a582fb4355f8e92816939791606183a431739b35ba1ebca0975949',
    'B': '2768a0090913389c047438e0728509cf95df626613261eec31d3eadb1892d7b7',
}
CHALLENGE = '77714afefd8321e250b444c1fbf5aabd29978324d5b931be06dc40bf8b389b1d'
LEGACY = '90117dc7bf4275921095268a51280642af817bdc73745b5f9a7dc38bd979c8af'


def legacy_groups(items, convert):
    """Project only historical positives; negatives have no unified gold label."""
    positive, negative = defaultdict(list), defaultdict(list)
    seen = set()
    for item in items:
        row, source, suite = item['row'], item['source'], item['suite']
        if source not in ('v72','v8e') or row['split']=='train':
            raise ValueError('Unexpected legacy source or train row')
        group = suite+':'+row['split']
        ident = group+':'+row['id']
        if ident in seen:
            raise ValueError('Duplicate legacy ID: '+ident)
        seen.add(ident)
        if 'NO_ACTION' in row.get('tags',[]) or row.get('action')=='REJECT':
            # This placeholder is only for tokenization, never for scoring.
            negative[group].append(dict(id=ident,text=row['text'],intent='NO_ACTION',entities=[],
                                        preferences=None,preference_known=[],entity_supervised=False))
        else:
            projected, reason = convert(row,source)
            if projected is None or reason:
                raise ValueError('Cannot project legacy positive: '+ident)
            positive[group].append(dict(projected,id=ident))
    return dict(positive), dict(negative)


def paired(a,b):
    if a['count']!=b['count']:
        raise ValueError('Mismatched paired suite size')
    ea={e['id'] for e in a['errors']}; eb={e['id'] for e in b['errors']}
    if len(ea)!=len(a['errors']) or len(eb)!=len(b['errors']):
        raise ValueError('Duplicate error IDs')
    if len(ea|eb)>a['count']:
        raise ValueError('Invalid error counts')
    return dict(both_correct=a['count']-len(ea|eb),both_wrong=len(ea&eb),
                only_a_correct=len(eb-ea),only_b_correct=len(ea-eb))


def main():
    import torch
    from transformers import AutoConfig, AutoModel, AutoTokenizer
    from build_unified_v9 import convert, load, require, output
    from motonlu_v9 import UnifiedNLU, encode, collate, INTENTS
    from preflight_motonlu_v9 import architecture, file_hash, FILES, V72_CHECKPOINT
    from train_motonlu_v9 import evaluate, VALIDATION_SHA, INITIAL_HEAD_SHA

    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--work',type=Path,required=True,help='V9-unified work directory')
    p.add_argument('--threads',type=int,default=6)
    a=p.parse_args()
    require(a.threads>=1,'Invalid threads')
    torch.set_num_threads(a.threads)
    work=a.work
    pilot=work/'pilot-v9b1'
    val=load((work/'validation-v9d1'/'validation.jsonl').read_bytes(),VALIDATION_SHA)
    challenge=load((pilot/'challenge.jsonl').read_bytes(),CHALLENGE)
    legacy=load((work/'candidate-v9b'/'legacy_benchmarks.jsonl').read_bytes(),LEGACY)
    require(len(val)==195 and len(challenge)==45 and len(legacy)==6349,'Unexpected suite count')
    positives,negatives=legacy_groups(legacy,convert)
    require(sum(map(len,positives.values()))==5279 and sum(map(len,negatives.values()))==1070,
            'Unexpected legacy projection counts')
    suites={'selection_replay':val,'challenge':challenge,**positives}
    result={}
    metas={}
    for variant,expected in CHECKPOINTS.items():
        path=work/f'train-v9d2-{variant}'
        report=json.loads((path/'training-report.json').read_text(encoding='utf-8'))
        meta=json.loads((path/'metadata.json').read_text(encoding='utf-8'))
        require(report['metadata']==meta and report['variant']==meta['variant']==variant,'Report metadata mismatch')
        require(meta['data_sha256']=={'train.jsonl':FILES['train.jsonl'][0],'validation.jsonl':VALIDATION_SHA}
                and meta['initial_head_sha256']==INITIAL_HEAD_SHA and meta['epochs']==3
                and meta['source_checkpoint']==(V72_CHECKPOINT if variant=='B' else None)
                and meta['experiment']=='v9d2-expanded-authored','Training provenance mismatch')
        require(report['best_epoch']==3 and report['best_checkpoint_sha256']==expected
                and file_hash(path/'best.pt')==expected,'Frozen checkpoint mismatch: '+variant)
        metas[variant]={k:v for k,v in meta.items() if k not in ('variant','source_checkpoint')}
        if variant=='B': require(metas['A']==metas['B'],'A/B settings mismatch')
        tok=AutoTokenizer.from_pretrained(path/'tokenizer',use_fast=True,local_files_only=True)
        require(tok.is_fast,'Expected fast tokenizer')
        config=AutoConfig.from_pretrained(path/'encoder_config',local_files_only=True)
        enc=AutoModel.from_config(config,attn_implementation='eager')
        require(architecture(enc,tok,[])==meta['architecture'],'Encoder architecture mismatch')
        model=UnifiedNLU(enc)
        model.load_state_dict(torch.load(path/'best.pt',map_location='cpu',weights_only=True),strict=True)
        model.eval()
        scored={}
        for name,rows in suites.items():
            data=[encode(r,tok) for r in rows]
            scored[name]=evaluate(model,rows,data,tok.pad_token_id)
            if name=='selection_replay':
                require(scored[name]==report['validation'],'Selection replay differs: '+variant)
            print(json.dumps(dict(variant=variant,suite=name,count=len(rows),full_exact=scored[name]['known_full_exact']),ensure_ascii=False),flush=True)
        raw_neg={}
        with torch.inference_mode():
            for name,rows in negatives.items():
                counts=Counter(); predictions=[]
                for start in range(0,len(rows),8):
                    chunk=rows[start:start+8]
                    batch=collate([encode(r,tok) for r in chunk],tok.pad_token_id)
                    logits=model(batch['input_ids'],batch['attention_mask'])[0]
                    require(torch.isfinite(logits).all().item(),'Nonfinite negative prediction')
                    for row,probs in zip(chunk,logits.softmax(-1)):
                        i=int(probs.argmax()); intent=INTENTS[i]; counts[intent]+=1
                        predictions.append(dict(id=row['id'],text=row['text'],intent=intent,confidence=float(probs[i])))
                raw_neg[name]=dict(count=len(rows),intent_counts=dict(counts),predictions=predictions)
        result[variant]=dict(checkpoint_sha256=expected,positive_and_challenge=scored,legacy_negative_raw=raw_neg)
        del model,enc
        gc.collect()
    comparison={name:paired(result['A']['positive_and_challenge'][name],result['B']['positive_and_challenge'][name]) for name in suites}
    payload=dict(checkpoints=CHECKPOINTS,legacy_positive=5279,legacy_negative=1070,challenge_count=45,
                 comparison=comparison,models=result,
                 note='Raw projected positive metrics only. Historical negative distributions are not V9 false-action rates. Challenge is authored and small; no calibration, policy, training or deployment claim.')
    dest=work/'evaluation-v9d3'; dest.mkdir(parents=True,exist_ok=True)
    output(dest/'report.json',(json.dumps(payload,ensure_ascii=False,indent=2)+'\n').encode())
    print(json.dumps(dict(pass_=True,report=str(dest/'report.json'),comparison=comparison),indent=2))


if __name__=='__main__': main()
