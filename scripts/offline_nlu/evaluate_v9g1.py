#!/usr/bin/env python3
"""Frozen checkpoint text evaluation on original and Android-normalized views."""
import argparse
from collections import Counter, defaultdict
import json
from pathlib import Path

from build_unified_v9 import convert, digest, jsonl, load, output, require
from evaluate_v9d3 import CHECKPOINTS, CHALLENGE, LEGACY, legacy_groups
from prepare_v9g1 import TRAIN_SHA, NORMALIZED_VAL_SHA, MOTO_SHA, normalized
from prepare_v9d1 import PILOT
from audit_v9f import VALID


def suites(work, candidate):
    val=load((work/'validation-v9d1/validation.jsonl').read_bytes(),VALID[0]);require(len(val)==195,'Validation count')
    challenge=load((work/'pilot-v9b1/challenge.jsonl').read_bytes(),CHALLENGE);require(len(challenge)==45,'Challenge count')
    legacy=load((work/'candidate-v9b/legacy_benchmarks.jsonl').read_bytes(),LEGACY);require(len(legacy)==6349,'Legacy count')
    pos,neg=legacy_groups(legacy,convert)
    require(sum(map(len,pos.values()))==5279 and sum(map(len,neg.values()))==1070,'Legacy projection count')
    nval=[normalized(r) for r in val]
    require(digest(jsonl(nval))==NORMALIZED_VAL_SHA,'Normalized validation pin drift')
    moto=load((candidate/'moto-holdout.jsonl').read_bytes(),MOTO_SHA);require(len(moto)==64,'Motorcycling suite count')
    require(all(normalized(r)==r for r in moto),'Motorcycling suite must be normalized')
    raw={'selection':val,'challenge':challenge,**pos}
    normal={name:[normalized(r) for r in rows] for name,rows in raw.items()}
    require(all([r['id'] for r in raw[k]]==[r['id'] for r in normal[k]] for k in raw),'Row alignment drift')
    return raw,normal,moto


def checkpoint_identity(work,kind,file_hash,head_sha,v72_checkpoint):
    from v9f5_candidate import DIRECTORY, CHECKPOINT_12K, TRAIN_12K, verify
    path=work/({'baseline':'train-v9d2-B','12k':DIRECTORY,'v9g1':'train-v9g1'}[kind])
    meta=json.loads((path/'metadata.json').read_text());report=json.loads((path/'training-report.json').read_text())
    require(report['metadata']==meta and report['variant']==meta['variant']=='B' and meta['source_checkpoint']==v72_checkpoint and meta['initial_head_sha256']==head_sha and meta['epochs']==3,'Checkpoint metadata mismatch')
    if kind=='12k':verify(path,report,meta,file_hash);expected=CHECKPOINT_12K
    elif kind=='baseline':
        expected=CHECKPOINTS['B'];require(meta['data_sha256']=={'train.jsonl':PILOT['train.jsonl'][0],'validation.jsonl':VALID[0]} and meta['experiment']=='v9d2-expanded-authored' and report['best_epoch']==3,'Baseline identity mismatch')
    else:
        require(meta['data_sha256']=={'train.jsonl':TRAIN_SHA,'validation.jsonl':NORMALIZED_VAL_SHA} and meta['experiment']=='v9g1' and meta['budget']=='epochs' and meta['total_updates']==750 and meta['validation_updates']==[250,500,750] and meta['warmup_updates']==75 and meta['original_validation_sha256']==VALID[0] and meta['reduced_size']==4000,'V9g.1 identity mismatch')
        require(report['best_epoch'] in (1,2,3) and report['best_update']==meta['validation_updates'][report['best_epoch']-1],'V9g.1 selection mismatch')
        expected=report['best_checkpoint_sha256']
    require(file_hash(path/'best.pt')==report['best_checkpoint_sha256']==expected,'Checkpoint hash mismatch')
    return path,meta,report,expected


def main():
    import torch
    from transformers import AutoConfig,AutoModel,AutoTokenizer
    from motonlu_v9 import UnifiedNLU
    from preflight_motonlu_v9 import architecture,file_hash,V72_CHECKPOINT
    from train_motonlu_v9 import INITIAL_HEAD_SHA
    from evaluate_v9e1 import compare
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--work',type=Path,required=True);p.add_argument('--candidate-dir',type=Path,required=True);p.add_argument('--checkpoint',choices=('baseline','12k','v9g1'),required=True);p.add_argument('--threads',type=int,default=6);p.add_argument('--out',type=Path,required=True);p.add_argument('--selection-only',action='store_true',help='Only selection replay (no holdouts)')
    a=p.parse_args();require(a.threads>=1 and not a.out.exists(),'Choose positive threads and fresh report path');torch.set_num_threads(a.threads)
    path,meta,report,expected=checkpoint_identity(a.work,a.checkpoint,file_hash,INITIAL_HEAD_SHA,V72_CHECKPOINT)
    raw,normal,moto=suites(a.work,a.candidate_dir)
    tok=AutoTokenizer.from_pretrained(path/'tokenizer',use_fast=True,local_files_only=True);require(tok.is_fast,'Expected fast tokenizer')
    encoder=AutoModel.from_config(AutoConfig.from_pretrained(path/'encoder_config',local_files_only=True),attn_implementation='eager');require(architecture(encoder,tok,[])==meta['architecture'],'Encoder architecture mismatch')
    model=UnifiedNLU(encoder);model.load_state_dict(torch.load(path/'best.pt',map_location='cpu',weights_only=True),strict=True)
    results={};groups=defaultdict(list)
    for r in moto:groups[r['source_family']].append(r)
    for view,by_name in [('original',raw),('normalized',normal),('moto',dict(all=moto,**groups))]:
        results[view]={}
        for name,rows in by_name.items():
            if a.selection_only and (view=='moto' or name!='selection'):continue
            res=compare(model,rows,tok);res.pop('decoder_seconds')
            if name=='selection' and view==('normalized' if a.checkpoint=='v9g1' else 'original'):
                require(res['greedy']==report['validation'],'Selected checkpoint replay mismatch')
            results[view][name]=res
            print(json.dumps(dict(view=view,suite=name,count=len(rows),greedy=res['greedy']['known_full_exact'],viterbi=res['viterbi']['known_full_exact'],false_executable=res['greedy']['counters'].get('false_executable_intent',0))),flush=True)
    payload=dict(checkpoint=a.checkpoint,checkpoint_sha256=expected,selection_only=a.selection_only,normalized_input=True,results=results,
        note='Original benchmark files unchanged. Original and normalized views scored separately with remapped character offsets and the same frozen checkpoint. Positive legacy projection only; historical negatives have no unified gold. New moto suite is manually authored text, not recorded STT. Raw intent/span/preferences only, not Android execution or V9Guard safety.')
    a.out.parent.mkdir(parents=True,exist_ok=True);output(a.out,(json.dumps(payload,ensure_ascii=False,indent=2)+'\n').encode());print(str(a.out),flush=True)


if __name__=='__main__':main()
