#!/usr/bin/env python3
"""Frozen motorcycle-focused V9g.1 subset. Never use benchmark scores for selection."""
import argparse
from collections import Counter, defaultdict
import hashlib
import heapq
import json
from pathlib import Path
import re

from audit_v9f import frozen, VALID
from build_unified_v9 import INTENTS, ROLES, PREFERENCES, digest, jsonl, key, load, output, require, spans
from prepare_unified_v9b1 import annotated, skeleton
from prepare_v9d1 import PILOT, LEGACY_SHA, HISTORIC
from stt_normalize import normalize_row
from v9f2 import audit as previous_audit, disjoint

ROOT = Path(__file__).resolve().parent
HOLDOUT_SHA = 'd6ad2c8e7f655a894385df87ef4832a801a90de60525ba6894c99dcfb4369857'
DIRECT_SHA = '7962bfa597a3eb06265834b7134d7a0a00fd2ec81dbb87a1d45baf0d62c28d71'
TRAIN_SHA = '7604cc33da73b459956784c370667df458956ac351112ecadb781b94a899c9db'
NORMALIZED_VAL_SHA = 'd68f58e9ba906472e686a5179f2b9247621f3cc4d386e4396afac7f478e3b80a'
MOTO_SHA = '8712d36476be7a22c982b5f4a228f0bfb2ff9dbd1e17dc83e86a642d30ace2ef'
SEED = 'v9g1-47'
# Combined families match the user-approved totals. Small reserved correction
# quotas retain legacy roles without training primarily on convoluted edits.
QUOTAS = {
    'route': 1360, 'route_correction': 40, 'loop': 350,
    'service_route': 290, 'service_nearby': 60,
    'STOP_COFFEE': 150, 'STOP_FUEL': 150, 'STOP_FOOD': 150, 'STOP_VIEWPOINT': 150,
    'ADD_PLACE': 200, 'replace': 175, 'replace_previous': 25,
    'REMOVE_STOP': 150, 'REMOVE_NEXT': 100, 'MOVE_UP': 75, 'MOVE_DOWN': 75,
    'NO_ACTION': 300, 'REJECT': 200,
}
GROUP_COUNTS = dict(route=18, loop=8, service=10, smart=12, edit=8, negative=8)
FILLER = re.compile(r'^(?:ascolta(?:mi)?|moto (?:chat|gps)|per (?:favore|piacere|il viaggio|il percorso)|una (?:cosa|richiesta)|ti chiedo(?: questo)?|(?:nel|sul) giro in corso|se possibile|ho deciso|ecco cosa vorrei|un cambio al programma)\b')
CONTRAST = re.compile(r'\b(?:anzi|invece (?:di|che)|al posto di|non piu|non cercare|rinuncio|non mi (?:serve|occorre)|smetti di cercare|niente)\b')


def normalized(row):
    spans(row['text'],row['entities'])
    n = normalize_row(row)
    spans(n['text'],n['entities'])
    require(n['text'] and normalize_row(n)==n, 'Nonidempotent/empty normalization: '+row['id'])
    require(set(n['preferences'] or []) <= set(n['preference_known']) <= set(PREFERENCES), 'Invalid preference mask')
    return n


def read_specs(path, expected_hash, training):
    raw=path.read_bytes()
    require(digest(raw)==expected_hash, 'Authored input changed: '+path.name)
    rows=[]
    for line in raw.decode('utf-8').splitlines():
        if not line or line.startswith('#'): continue
        group,intent,spec=line.split('|')
        row=annotated('train' if training else 'challenge',intent,spec,
                      f'v9g1:{"direct" if training else "moto"}:{len(rows)+1:03d}')
        require(group in GROUP_COUNTS and normalized(row)==row,'Expected normalized authored row')
        row.update(source='v9g1-direct' if training else 'v9g1-moto',source_family=group)
        rows.append(row)
    require(len({key(r['text']) for r in rows})==len(rows),'Duplicate authored text')
    require((len(rows)==72 if training else Counter(r['source_family'] for r in rows)==GROUP_COUNTS), 'Authored suite count drift')
    return rows


def bucket(row):
    intent=row['intent']; roles={e['role'] for e in row['entities']}
    if intent=='NEW_ROUTE':
        if any(p.startswith(('POI_','TOURIST_')) for p in (row['preferences'] or [])): return 'service_route'
        return 'route_correction' if 'REJECTED_LOCATION' in roles else 'route'
    if intent=='NEARBY_SERVICE':return 'service_nearby'
    if intent=='ROUND_TRIP':return 'loop'
    if intent=='REPLACE_DESTINATION':return 'replace_previous' if 'PREVIOUS_PLACE' in roles else 'replace'
    return intent


def features(row):
    roles=tuple(e['role'] for e in row['entities']); text=row['text']; words=len(text.split())
    pos=set(row['preferences'] or []); known=set(row['preference_known'])
    result={('roles',roles),('source',row['source']),('length', 'short' if words<=6 else 'medium' if words<=12 else 'long'),
            ('pref_mask', 'none' if not known else 'full' if known==set(PREFERENCES) else 'partial')}
    result.update(('positive',p) for p in pos)
    result.update(('negative',p) for p in known-pos)
    if row['review_category']:result.add(('review',row['review_category']))
    for e in row['entities']:
        value=e['text']; role=e['role']
        if role in ('DESTINATION','WAYPOINT','STOP_LOCATION','STOP_NAME','PREVIOUS_PLACE','REJECTED_LOCATION'):
            form='address' if re.search(r'\b(?:via|viale|piazza|corso|strada|vicolo|largo)\b',value) else 'multiword' if ' ' in value else 'single'
            result.add(('entity_form',role,form))
        if role in ('DURATION','STOP_TIME','STOP_DISTANCE','MAX_EXTRA_TIME','MAX_EXTRA_DISTANCE','STOP_NUMBER'):
            result.add(('quantity_form',role,'digit' if re.search(r'\d',value) else 'word'))
            if role=='DURATION':result.add(('loop_unit','km' if re.search(r'\b(?:km|chilometr[oi])\b',value) else 'time'))
    return result


def stop_number(value):
    """The accepted positive selector range and word forms in V9Guard.ordinal."""
    v=key(value)
    if re.fullmatch(r'[0-9]+',v):
        n=int(v)
        return n if 1<=n<=32 else None
    cardinal='uno due tre quattro cinque sei sette otto nove dieci undici dodici tredici quattordici quindici sedici diciassette diciotto diciannove venti ventuno ventidue ventitre ventiquattro venticinque ventisei ventisette ventotto ventinove trenta trentuno trentadue'.split()
    ordinal='prima seconda terza quarta quinta sesta settima ottava nona decima'.split()
    if v in ('un','una'):return 1
    if v in cardinal:return cardinal.index(v)+1
    if v in ordinal:return ordinal.index(v)+1
    return None


def quality(row):
    text=key(row['text']); words=len(text.split()); roles={e['role'] for e in row['entities']}
    # Lower is better. Do not penalize functional avoidances or necessary
    # negative examples; downrank fillers, multiple correction cues and large
    # absolute stop indices but do not assume indices >8 are invalid.
    penalty=2*max(0,words-8)+12*bool(FILLER.search(text))
    if row['intent'] not in ('NO_ACTION','REJECT'):
        penalty+=10*bool(CONTRAST.search(text))
        if row['intent']=='NEARBY_SERVICE':penalty+=8*bool(re.search(r'\b(?:non|fra|invece|rinuncio|niente)\b',text))
    for e in row['entities']:
        if e['role']=='STOP_NUMBER':
            n=stop_number(e['text'])
            penalty+=18*(n is None or n>8)
    return penalty, hashlib.sha256((SEED+':'+row['id']).encode()).hexdigest()


def select_group(rows, quota):
    require(len(rows)>=quota,'Insufficient usable rows for quota')
    ordered=sorted(rows,key=quality)
    by_id={r['id']:r for r in ordered}
    slots={r['id']:skeleton(r) for r in ordered}
    feats={r['id']:features(r) for r in ordered}
    chosen=[]; used=set(); seen=Counter(); covered=Counter()
    def take(r):
        ident=r['id']; require(ident not in used,'Duplicate selection')
        chosen.append(r);used.add(ident);seen[slots[ident]]+=1;covered.update(feats[ident])
    # Exactly the manually authored additions, within quotas, replace old rows.
    for r in ordered:
        if r['source']=='v9g1-direct':take(r)
    require(len(chosen)<=quota,'Direct rows exceed quota')
    # First cover each observed supervision/role/form/review feature, including
    # rare preferences, then fill evenly across masked structural variants.
    wanted=set().union(*feats.values())
    while wanted-set(covered) and len(chosen)<quota:
        missing=wanted-set(covered)
        best=min((r for r in ordered if r['id'] not in used),
                 key=lambda r:(-len(feats[r['id']]&missing),quality(r)))
        require(feats[best['id']]&missing,'Coverage impossible')
        take(best)
    require(wanted<=set(covered),'Coverage does not fit quota')
    bins=defaultdict(list)
    for r in reversed(ordered):
        if r['id'] not in used:bins[slots[r['id']]].append(r)
    # A second/third variant of an already represented structure is less
    # valuable than a comparable short unseen structure. Length/complexity
    # still matter; this is not random subsampling or hard cap of all patterns.
    def priority(k):
        penalty,tie=quality(bins[k][-1]);return (penalty+8*seen[k],seen[k],tie,k)
    heap=[priority(k) for k in bins];heapq.heapify(heap)
    while len(chosen)<quota:
        _,_,_,k=heapq.heappop(heap)
        take(bins[k].pop())
        if bins[k]:heapq.heappush(heap,priority(k))
    return chosen


def report_coverage(rows):
    return dict(rows=len(rows),intents=Counter(r['intent'] for r in rows),buckets=Counter(map(bucket,rows)),
        sources=Counter(r['source'] for r in rows),patterns=len({skeleton(r) for r in rows}),
        roles=Counter(e['role'] for r in rows for e in r['entities']),
        positives=Counter(p for r in rows for p in (r['preferences'] or [])),
        known_negatives=Counter(p for r in rows for p in r['preference_known'] if p not in (r['preferences'] or [])),
        length=Counter('short' if len(r['text'].split())<=6 else 'medium' if len(r['text'].split())<=12 else 'long' for r in rows),
        review=Counter(r['review_category'] for r in rows if r['review_category']),
        loop_km=sum(bucket(r)=='loop' and ('loop_unit','km') in features(r) for r in rows),
        nearby=sum(bucket(r)=='service_nearby' for r in rows))


def prepare(work,out,personal=None,check_pins=True):
    from evaluate_v9e5 import cases,suite,old_cases
    require(out.resolve() not in (work.resolve(),(work/'pilot-v9b1').resolve(),(work/'validation-v9d1').resolve(),(work/'candidate-v9b').resolve()),'Use separate output directory')
    original=frozen(work/'pilot-v9b1/train.jsonl',PILOT['train.jsonl'])
    val=frozen(work/'validation-v9d1/validation.jsonl',VALID)
    challenge=frozen(work/'pilot-v9b1/challenge.jsonl',PILOT['challenge.jsonl'])
    legacy=[x['row'] for x in load((work/'candidate-v9b/legacy_benchmarks.jsonl').read_bytes(),LEGACY_SHA)]
    require(len(legacy)==6349,'Unexpected legacy count')
    historic=[]
    for name,(h,n) in HISTORIC.items():
        rr=[r for r in load((ROOT/name).read_bytes(),h) if r['split']!='train'];require(len(rr)==n,'Historic changed');historic.extend(rr)
    old=old_cases(suite()[1].decode())+cases(suite()[0].decode())
    f2=cases(suite(v9f2=True)[0].decode(),v9f2=True)
    isolation=previous_audit(work,personal)
    private=cases(suite(personal)[0].decode(),True) if personal else []
    # The independent new suite was authored and pinned before the direct
    # additions or selection. Only use its text/shape to exclude leakage.
    moto=read_specs(ROOT/'v9g1_moto_holdout.txt',HOLDOUT_SHA,False)
    direct=read_specs(ROOT/'v9g1_direct_train.txt',DIRECT_SHA,True)
    held=val+challenge+legacy+historic+old+f2
    forbidden={key(r['text']) for r in held+moto}
    original_keys={key(r['text']) for r in original}
    require(not original_keys&{key(r['text']) for r in moto},'New holdout exact overlap with parent')
    require(not {key(r['text']) for r in held}&{key(r['text']) for r in moto},'New holdout exact overlap with historic suites')
    require(not original_keys&{key(r['text']) for r in direct},'Authored duplicate parent row')
    blocked_shapes={skeleton(r) for r in val+challenge+f2+moto}
    require(not any(key(r['text']) in forbidden or skeleton(r) in blocked_shapes for r in direct),'Direct row overlaps held-out text/shape')
    usable=[]; exclusion=Counter()
    for row in original:
        r=normalized(row)
        if any(e['role']=='STOP_NUMBER' and stop_number(e['text']) is None for e in r['entities']):exclusion['unsupported_stop_number']+=1
        elif key(r['text']) in forbidden:exclusion['exact']+=1
        elif skeleton(r) in blocked_shapes:exclusion['shape']+=1
        else:usable.append(r)
    usable+=direct
    require(len({key(r['text']) for r in usable})==len(usable),'Normalized duplicate candidate text')
    groups=defaultdict(list)
    for r in usable:groups[bucket(r)].append(r)
    require(set(groups)==set(QUOTAS),'Unexpected group')
    selected=[]
    for name,n in QUOTAS.items():selected.extend(select_group(groups[name],n))
    # Stable output order, independent of dictionary or hash seed ordering.
    selected.sort(key=lambda r:r['id'])
    c=report_coverage(selected)
    require(len(selected)==4000 and dict(c['buckets'])==QUOTAS,'Quota failure')
    require(set(c['intents'])==set(INTENTS) and set(c['roles'])==set(ROLES) and set(c['positives'])==set(PREFERENCES) and set(c['known_negatives'])==set(PREFERENCES),'Label coverage lost')
    require(c['sources']['v9g1-direct']==len(direct),'Direct rows lost')
    disjoint(moto,selected,'V9g.1 motorcycling holdout')
    disjoint(f2,selected,'V9f.2 holdout')
    require(not {key(r['text']) for r in selected}&forbidden,'Heldout text overlap')
    if private:disjoint(private,selected,'Private audit (does not change selection)')
    nval=[normalized(r) for r in val]
    require(len({key(r['text']) for r in nval})==195,'Normalized validation collision')
    files={'train.jsonl':jsonl(selected),'validation.jsonl':jsonl(nval),'moto-holdout.jsonl':jsonl(moto)}
    hashes={k:digest(v) for k,v in files.items()}
    if check_pins:require(hashes=={'train.jsonl':TRAIN_SHA,'validation.jsonl':NORMALIZED_VAL_SHA,'moto-holdout.jsonl':MOTO_SHA},'V9g.1 corpus pin mismatch')
    body=dict(experiment='v9g1',parent_sha256=PILOT['train.jsonl'][0],original_validation_sha256=VALID[0],
        authored_train_sha256=DIRECT_SHA,holdout_spec_sha256=HOLDOUT_SHA,sha256=hashes,coverage=c,
        exclusions=exclusion,previous_holdout_audit=isolation,unseen_moto_texts=len(moto),
        moto_shapes_overlap_parent=len({skeleton(r) for r in moto}&{skeleton(r) for r in original}),
        moto_shapes_overlap_prior_evaluation=len({skeleton(r) for r in moto}&{skeleton(r) for r in held}),
        note='No scores used in selection. Text/shape disjointness is not semantic or natural speech independence. Original benchmark files unchanged. Private overlap audit only if --personal supplied.')
    files['report.json']=(json.dumps(body,ensure_ascii=False,indent=2,sort_keys=True)+'\n').encode()
    out.mkdir(parents=True,exist_ok=True)
    for k,data in files.items():require(not (out/k).exists() or (out/k).read_bytes()==data,'Existing output differs: '+k)
    for k,data in files.items():output(out/k,data)
    return body


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--work',type=Path,required=True);p.add_argument('--out',type=Path,required=True);p.add_argument('--personal',type=Path)
    a=p.parse_args();print(json.dumps(prepare(a.work,a.out,a.personal),indent=2,sort_keys=True))
