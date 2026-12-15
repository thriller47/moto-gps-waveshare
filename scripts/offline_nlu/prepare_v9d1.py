#!/usr/bin/env python3
"""Expand V9 model-selection validation without modifying any frozen split."""
import argparse
from collections import Counter
import json
from pathlib import Path

from build_unified_v9 import INTENTS, digest, key, load, require, jsonl, output
from prepare_unified_v9b1 import annotated, skeleton

ROOT = Path(__file__).resolve().parent
PILOT = {
    'train.jsonl': ('aa82cd4b324599f278593317f39aaf1f6514c5fcfd22f832993b950117bcb8d3',17729),
    'validation.jsonl': ('793b7c45b398f65692cd92b1ddf09bbc84dc2eb5fab4b3ab5211091de6aa1946',45),
    'challenge.jsonl': ('77714afefd8321e250b444c1fbf5aabd29978324d5b931be06dc40bf8b389b1d',45),
}
AUTHORED_SHA = 'edfd19d48640a97a1d0f9acc73d82466211eab43d1a039512b824fa5aea1bd93'
LEGACY_SHA = '90117dc7bf4275921095268a51280642af817bdc73745b5f9a7dc38bd979c8af'
HISTORIC = {
    'blind_v5.jsonl': ('98e2b994d660d456cb33bae43b5914ebd7d4d604fbb0b108d430dfddb0fdcc4e',30),
    'dataset_v2.jsonl': ('f4da379959652ec392dc731c24363b62dd00c1fcaf8233085af95ab42f365b84',600),
}


def cases(raw):
    rows = []
    for line in raw.splitlines():
        if not line or line.startswith('#'):
            continue
        intent,*specs = line.split('|')
        require(intent in INTENTS and len(specs)==10, 'Invalid authored family: '+intent)
        for i,spec in enumerate(specs):
            row=annotated('validation',intent,spec,f'v9d1:validation:{intent}:{i}')
            row['source']='v9d1-authored'
            rows.append(row)
    require(Counter(r['intent'] for r in rows)==Counter({i:10 for i in INTENTS}), 'Unbalanced authored suite')
    require(len({r['id'] for r in rows})==150, 'Duplicate case IDs')
    return rows


def audit(train, validation, challenge, legacy, historic, new):
    forbidden={key(r['text']) for r in train+validation+challenge+historic}
    forbidden.update(key(r['row']['text']) for r in legacy)
    shapes={skeleton(r) for r in train+validation+challenge}
    problems=[]
    for row in new:
        text, shape=key(row['text']),skeleton(row)
        reasons=[]
        if text in forbidden: reasons.append('exact')
        if shape in shapes: reasons.append('skeleton')
        if reasons: problems.append(dict(id=row['id'],text=row['text'],reasons=reasons))
        forbidden.add(text); shapes.add(shape)
    require(not problems,'Validation collision: '+json.dumps(problems,ensure_ascii=False))
    return validation+new


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--pilot',type=Path,required=True)
    p.add_argument('--base',type=Path,required=True)
    p.add_argument('--out',type=Path,required=True)
    a=p.parse_args()
    require(a.out.resolve() not in (a.pilot.resolve(),a.base.resolve()),'Use a separate output directory')
    splits={}
    for name,(h,n) in PILOT.items():
        rows=load((a.pilot/name).read_bytes(),h)
        require(len(rows)==n,'Pilot count mismatch: '+name)
        splits[name]=rows
    legacy=load((a.base/'legacy_benchmarks.jsonl').read_bytes(),LEGACY_SHA)
    require(len(legacy)==6349,'Legacy benchmark count mismatch')
    historic=[]
    for name,(h,n) in HISTORIC.items():
        rows=[r for r in load((ROOT/name).read_bytes(),h) if r['split']!='train']
        require(len(rows)==n,'Historic count mismatch: '+name)
        historic.extend(rows)
    raw=(ROOT/'v9d1_validation.txt').read_bytes()
    require(digest(raw)==AUTHORED_SHA,'Authored source changed')
    new=cases(raw.decode('utf-8'))
    val=audit(splits['train.jsonl'],splits['validation.jsonl'],splits['challenge.jsonl'],legacy,historic,new)
    counts=Counter(r['intent'] for r in val)
    require(counts==Counter({i:13 for i in INTENTS}),'Extended validation imbalance')
    data=jsonl(val)
    report=dict(count=len(val),new=len(new),intent_counts=dict(counts),train_sha256=PILOT['train.jsonl'][0],
                original_validation_sha256=PILOT['validation.jsonl'][0],challenge_sha256=PILOT['challenge.jsonl'][0],
                authored_sha256=AUTHORED_SHA,validation_sha256=digest(data),historic_screen=len(historic),legacy_screen=len(legacy),
                known_preference_rows=sum(bool(r['preference_known']) for r in val),
                known_preference_labels=sum(len(r['preference_known']) for r in val),
                non_executable=sum(r['intent'] in ('NO_ACTION','REJECT') for r in val),
                note='Authored model-selection validation only; not independent natural blind gold. No training/challenge changes.')
    a.out.mkdir(parents=True,exist_ok=True)
    output(a.out/'validation.jsonl',data)
    output(a.out/'report.json',(json.dumps(report,indent=2)+'\n').encode())
    print(json.dumps(report,indent=2))


if __name__=='__main__': main()
