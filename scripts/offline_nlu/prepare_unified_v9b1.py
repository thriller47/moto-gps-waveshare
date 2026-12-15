#!/usr/bin/env python3
"""Frozen V9b candidate + small authored contrast pilot. No training."""
import argparse
from collections import Counter
import json
from pathlib import Path
import re
from build_unified_v9 import INTENTS, CONTEXT, ROLES, PREFERENCES, digest, key, load, spans, require, jsonl, output

ROOT = Path(__file__).resolve().parent
BASE_SHA = '1cb9c09f231cc89629facbd59267ce6bde2bd5a1cf67b108e65b84f930f51b90'
SPLITS = ('train','validation','challenge')
POI = {p for p in PREFERENCES if p.startswith('POI_')}
MARK = re.compile(r'\[([A-Z_]+):([^\[\]]+)\]')


def annotated(split, intent, spec, ident):
    marked, _, labels = spec.partition('#')
    text, entities, end = '', [], 0
    for m in MARK.finditer(marked):
        text += marked[end:m.start()]
        a = len(text)
        text += m[2]
        entities.append(dict(role=m[1], start=a, end=len(text), text=m[2]))
        end = m.end()
    text += marked[end:]
    require('[' not in text and ']' not in text, 'Malformed annotation: '+ident)
    spans(text, entities)
    pos = set(x for x in labels.split(',') if x and not x.startswith('!'))
    neg = {x[1:] for x in labels.split(',') if x.startswith('!')}
    require(pos | neg <= set(PREFERENCES) and not pos & neg, 'Invalid preferences: '+ident)
    require(intent in INTENTS and split in SPLITS, 'Unknown split/intent')
    if intent == 'NEARBY_SERVICE':
        require(len(pos & POI)==1, 'Nearby category required')
        neg |= POI-pos
    roles = Counter(e['role'] for e in entities)
    if intent in CONTEXT or intent in ('NO_ACTION','REJECT'):
        require(not pos and not neg, 'Unexpected route preferences')
    if intent == 'NEW_ROUTE': require(roles['DESTINATION']==1 and set(roles)<={'DESTINATION','WAYPOINT','REJECTED_LOCATION','STOP_LOCATION','DURATION'}, 'Route slots')
    if intent == 'ROUND_TRIP': require(roles['DURATION']==1 and set(roles)<={'DURATION','WAYPOINT'}, 'Round trip slots')
    if intent == 'ADD_PLACE': require(roles=={'WAYPOINT':1}, 'Add slots')
    if intent == 'REPLACE_DESTINATION': require(roles['DESTINATION']==1 and roles['PREVIOUS_PLACE']<=1 and set(roles)<={'DESTINATION','PREVIOUS_PLACE'}, 'Replace slots')
    if intent == 'REMOVE_STOP': require(roles in ({'STOP_NAME':1},{'STOP_NUMBER':1}), 'Remove slots')
    if intent in ('MOVE_UP','MOVE_DOWN'): require(roles=={'STOP_NUMBER':1}, 'Move slots')
    if intent in ('REMOVE_NEXT','NO_ACTION','REJECT','NEARBY_SERVICE'): require(not roles, 'Unexpected slots')
    if intent.startswith('STOP_'):
        require(set(roles)<={'STOP_TIME','STOP_DISTANCE','STOP_HALF','STOP_SOON','MAX_EXTRA_TIME','MAX_EXTRA_DISTANCE'} and sum(n for r,n in roles.items() if r.startswith('STOP_'))==1 and all(n==1 for n in roles.values()), 'Service slots')
    return dict(id=ident, text=text, intent=intent, entities=entities,
                preferences=[p for p in PREFERENCES if p in pos] if pos or neg else None,
                preference_known=[p for p in PREFERENCES if p in pos|neg],
                entity_supervised=intent not in ('NO_ACTION','REJECT'), source='v9b1-authored',
                source_family=ident, review_category=None, requires_active=intent in CONTEXT, split=split)


def cases(raw):
    result=[]
    for line in raw.splitlines():
        if not line or line.startswith('#'): continue
        split,intent,*specs=line.split('|')
        require(len(specs)==(2 if split=='train' else 3), 'Unexpected suite size')
        for i,spec in enumerate(specs):
            result.append(annotated(split,intent,spec,f'v9b1:{split}:{intent}:{i}'))
    expected=Counter({(s,i):2 if s=='train' else 3 for s in SPLITS for i in INTENTS})
    require(Counter((r['split'],r['intent']) for r in result)==expected, 'Incomplete suite')
    require(len({key(r['text']) for r in result})==len(result), 'Duplicate authored text')
    return result


def skeleton(r):
    text=r['text']
    for e in reversed(r['entities']):
        text=text[:e['start']]+' SLOT '+text[e['end']:]
    return key(text)


def audit(train, legacy, historic, authored):
    forbidden={key(r['row']['text']) for r in legacy}|{key(r['text']) for r in historic}|{key(r['text']) for r in train}
    collisions=[r['id'] for r in authored if key(r['text']) in forbidden]
    require(not collisions, 'Authored exact collisions: '+str(collisions))
    training=train+[r for r in authored if r['split']=='train']
    train_shapes={skeleton(r) for r in training}
    val=[r for r in authored if r['split']=='validation']
    challenge=[r for r in authored if r['split']=='challenge']
    val_shapes={skeleton(r) for r in val}
    overlaps=[r['id'] for r in val+challenge if skeleton(r) in train_shapes or (r['split']=='challenge' and skeleton(r) in val_shapes)]
    require(not overlaps, 'Authored template collisions: '+str(overlaps))
    return training,val,challenge


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--base',type=Path,required=True)
    p.add_argument('--out',type=Path,required=True)
    a=p.parse_args()
    train=load((a.base/'train.jsonl').read_bytes(),BASE_SHA)
    legacy=load((a.base/'legacy_benchmarks.jsonl').read_bytes(),'90117dc7bf4275921095268a51280642af817bdc73745b5f9a7dc38bd979c8af')
    require(len(train)==17699 and len(legacy)==6349, 'Base corpus changed')
    hist=[]
    for name,h,count in [('blind_v5.jsonl','98e2b994d660d456cb33bae43b5914ebd7d4d604fbb0b108d430dfddb0fdcc4e',30),('dataset_v2.jsonl','f4da379959652ec392dc731c24363b62dd00c1fcaf8233085af95ab42f365b84',600)]:
        rows=[r for r in load((ROOT/name).read_bytes(),h) if r['split']!='train']
        require(len(rows)==count,'Historic split changed')
        hist.extend(rows)
    raw=(ROOT/'v9b1_cases.txt').read_bytes()
    authored=cases(raw.decode('utf-8'))
    train,val,challenge=audit(train,legacy,hist,authored)
    # Positive legacy validation only, with legacy semantics: diagnostic, not new gold.
    from build_unified_v9 import convert
    diagnostic=[]
    for item in legacy:
        row=item['row']
        if item['suite'].endswith('/dataset.jsonl') and row['split']=='validation' and 'NO_ACTION' not in row.get('tags',[]) and row.get('action')!='REJECT':
            converted,reason=convert(row,item['source'])
            require(not reason,'Unexpected legacy conversion')
            diagnostic.append(converted)
    require(len(diagnostic)==773,'Legacy validation count changed')
    # Keep authored challenge and legacy diagnostics out of training/selection.
    payloads={'train.jsonl':jsonl(train),'validation.jsonl':jsonl(val),'challenge.jsonl':jsonl(challenge),'legacy_positive_validation.jsonl':jsonl(diagnostic)}
    report=dict(counts={k:len(v) for k,v in [('train',train),('validation',val),('challenge',challenge),('legacy_positive_validation',diagnostic)]},intent_counts=dict(Counter(r['intent'] for r in train)),base_sha256=BASE_SHA,authored_sha256=digest(raw),sha256={k:digest(v) for k,v in payloads.items()},note='Small authored pilot; not independent blind gold. Exact/skeleton screening is not semantic deduplication. No training yet.')
    payloads['report.json']=(json.dumps(report,indent=2)+'\n').encode()
    a.out.mkdir(parents=True,exist_ok=True)
    for name,data in payloads.items(): output(a.out/name,data)
    print(json.dumps(report,indent=2))


if __name__=='__main__': main()
