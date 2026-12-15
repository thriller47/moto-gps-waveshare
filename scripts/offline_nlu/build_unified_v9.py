#!/usr/bin/env python3
"""V9b candidate corpus; preserve legacy gold and defer unresolved policy."""
import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path
import re
import unicodedata
import zipfile

ROOT = Path(__file__).resolve().parent
SOURCES = {
    'v72/dataset.jsonl': '22c29da04f3731f2c3d4f8ee3060bdd041aced836735833f681ab089909a2377',
    'v72/novel.jsonl': 'b849110d4922056d82dd9033fc17d8a6472617f7a1f4ac0cea4a4a1c2bf0f054',
    'v72/stt.jsonl': '60d3c006e9048ab5a534b6e8730860084b5a262ac2a3929eeb9300ff396e6db2',
    'v8e-contextual/dataset.jsonl': '5deb01c71bc6f85dc9911ca762513bd6d628e352c77b13fc57c8ece0b1e4148e',
}
REVIEW = {
    'negative_review.jsonl': '88181654d5b70d71361adf03302e5a6c44a2dec9f174a880c08a65c9eda59121',
    'route_relabel_candidates.jsonl': '97bdf90624b74a8d7c0b3d065cf1369e43b6e07cf71779d3b5a0a9694d65510e',
}
MODES = dict(POINT_TO_POINT='NEW_ROUTE', ROUND_TRIP='ROUND_TRIP', NEARBY_SERVICE='NEARBY_SERVICE')
CONTEXT = 'STOP_COFFEE STOP_FUEL STOP_FOOD STOP_VIEWPOINT ADD_PLACE REPLACE_DESTINATION REMOVE_STOP REMOVE_NEXT MOVE_UP MOVE_DOWN'.split()
INTENTS = list(MODES.values()) + CONTEXT + ['NO_ACTION', 'REJECT']
ROLES = 'DESTINATION WAYPOINT STOP_LOCATION DURATION REJECTED_LOCATION STOP_TIME STOP_DISTANCE STOP_HALF STOP_SOON MAX_EXTRA_TIME MAX_EXTRA_DISTANCE STOP_NAME STOP_NUMBER PREVIOUS_PLACE'.split()
PREFERENCES = 'AVOID_HIGHWAYS CURVY_LOW CURVY_MEDIUM CURVY_HIGH PREFER_HAIRPINS ASPHALT_ONLY AVOID_BAD_WEATHER SERVICE_ALONG_ROUTE MIDPOINT HIGHWAY_THRESHOLD POI_RESTAURANT POI_BAR POI_CAFE POI_HOTEL POI_FUEL TOURIST_BELVEDERE TOURIST_VETTA TOURIST_CASCATA TOURIST_CASTELLO TOURIST_LAGO TOURIST_SPIAGGIA TOURIST_TERME_NATURALI TOURIST_ROVINE TOURIST_ARCHEOLOGIA TOURIST_MONUMENTO TOURIST_MUSEO TOURIST_PARCO TOURIST_GIARDINO TOURIST_RISERVA TOURIST_ATTRAZIONE'.split()
NO_ACTION = {'legacy_no_action_candidate', 'preserve_no_action'}
REJECT = {'information_or_recollection', 'information_unsupported', 'ambiguous', 'multi_action', 'conflicting_constraints'}
DEFER = {'cancellation_context_review', 'range_invalid', 'decimal_needs_policy', 'zero_timing_needs_policy', 'unsupported_reorder'}


def require(ok, message):
    if not ok:
        raise ValueError(message)


def digest(data):
    return hashlib.sha256(data).hexdigest()


def load(data, expected=None):
    require(expected is None or digest(data) == expected, 'Frozen input hash mismatch')
    return [json.loads(line) for line in data.decode('utf-8').splitlines() if line.strip()]


def key(text):
    text = ''.join(c for c in unicodedata.normalize('NFKD', text.casefold()) if not unicodedata.category(c).startswith('M'))
    return ' '.join(re.sub(r'[^\w\s]', ' ', text).split())


def spans(text, entities):
    end = 0
    for e in entities:
        a, b = e['start'], e['end']
        require(e['role'] in ROLES and type(a) is int and type(b) is int and end <= a < b <= len(text) and text[a:b] == e['text'], 'Invalid span: '+text)
        end = b


def convert(row, source, review=None, proposal=None):
    text = row['text']
    neg = 'NO_ACTION' in row.get('tags', []) or row.get('action') == 'REJECT'
    entities = sorted(row['entities'], key=lambda e:e['start'])
    preferences = None
    if neg:
        require(review is not None and review['text'] == text and not entities, 'Missing/mismatched negative review')
        category = review['category']
        if category == 'new_route_candidate':
            require(proposal is not None and proposal['text'] == text and proposal['status'] == review['status'], 'Missing/mismatched route proposal')
            if review['status'] == 'ambiguous_place_review':
                return None, 'ambiguous_place_review'
            require(review['status'] == 'route_relabel_candidate' and proposal['proposal']['intent'] == 'NEW_ROUTE', 'Unexpected route proposal')
            intent, entities = 'NEW_ROUTE', proposal['proposal']['entities']
        elif category in NO_ACTION:
            intent = 'NO_ACTION'
        elif category in REJECT:
            intent = 'REJECT'
        elif category in DEFER:
            return None, category
        else:
            raise ValueError('Unknown review category: '+category)
    elif source == 'v72':
        modes = set(row['tags']) & MODES.keys()
        require(len(modes) == 1, 'Invalid V7.2 mode')
        intent = MODES[next(iter(modes))]
        preferences = [t for t in PREFERENCES if t in row['tags']]
        require(set(row['tags']) == set(modes) | set(preferences), 'Unknown V7.2 tag')
    else:
        intent = row['action']
        require(intent in CONTEXT, 'Unknown contextual action')
        if intent in ('ADD_PLACE', 'REPLACE_DESTINATION'):
            role = 'WAYPOINT' if intent == 'ADD_PLACE' else 'DESTINATION'
            entities = [dict(e, role=role) if e['role'] == 'PLACE' else e for e in entities]
    spans(text, entities)
    roles = Counter(e['role'] for e in entities)
    require(intent in INTENTS and roles['DESTINATION'] == int(intent in ('NEW_ROUTE','REPLACE_DESTINATION')), 'Destination mismatch')
    if intent == 'ADD_PLACE': require(roles == {'WAYPOINT':1}, 'Invalid added waypoint')
    if intent == 'REPLACE_DESTINATION': require(set(roles) <= {'DESTINATION','PREVIOUS_PLACE'} and roles['PREVIOUS_PLACE'] <= 1, 'Invalid replacement')
    if intent == 'REMOVE_STOP': require(roles in ({'STOP_NAME':1},{'STOP_NUMBER':1}), 'Invalid removal')
    if intent in ('MOVE_UP','MOVE_DOWN'): require(roles == {'STOP_NUMBER':1}, 'Invalid reorder')
    if intent == 'REMOVE_NEXT': require(not roles, 'Unexpected next-stop slots')
    if intent.startswith('STOP_'):
        require(set(roles) <= {'STOP_TIME','STOP_DISTANCE','STOP_HALF','STOP_SOON','MAX_EXTRA_TIME','MAX_EXTRA_DISTANCE'} and all(n == 1 for n in roles.values()) and sum(n for r,n in roles.items() if r.startswith('STOP_')) <= 1, 'Invalid service slots')
    if intent in ('NO_ACTION','REJECT'): require(not entities and preferences is None, 'Non-executable row carries slots')
    if preferences is not None:
        require(sum(p.startswith('CURVY_') for p in preferences) <= 1 and sum(p.startswith('POI_') for p in preferences) <= 1, 'Exclusive preference conflict')
    return dict(id=source+':'+row['id'], text=text, intent=intent, entities=entities,
                preferences=preferences, preference_known=PREFERENCES if preferences is not None else [],
                entity_supervised=intent not in ('NO_ACTION','REJECT'), source=source,
                source_family=row.get('family',row.get('group')), review_category=review['category'] if neg else None), None


def build(inputs, reviews, proposals, historical):
    review_by = {(r['source'],r['id']):r for r in reviews}
    prop_by = {(r['source'],r['id']):r for r in proposals}
    require(len(review_by) == len(reviews) == 3350 and len(prop_by) == len(proposals) == 196, 'Unexpected review coverage')
    held, candidates = [], []
    for name, rows in inputs.items():
        source = 'v72' if name.startswith('v72/') else 'v8e'
        for row in rows:
            if name.endswith('/dataset.jsonl') and row['split'] == 'train':
                candidates.append((source,row))
            else:
                held.append(dict(source=source,suite=name,row=row))
    require(Counter(s for s,_ in candidates) == {'v72':8000,'v8e':10000} and len(held) == 6349, 'Unexpected source splits')
    forbidden = {key(r['row']['text']) for r in held} | {key(r['text']) for r in historical}
    seen, used, train, deferred = set(), set(), [], []
    for source,row in candidates:
        ident = (source,row['id'])
        k = key(row['text'])
        require(k and k not in seen, 'Duplicate training text: '+row['id'])
        seen.add(k)
        neg = 'NO_ACTION' in row.get('tags',[]) or row.get('action') == 'REJECT'
        require(neg == (ident in review_by), 'Review mismatch: '+row['id'])
        if neg: used.add(ident)
        out, reason = convert(row,source,review_by.get(ident),prop_by.get(ident))
        if k in forbidden: reason = 'heldout_collision'
        if reason: deferred.append(dict(source=source,reason=reason,row=row))
        else: train.append(out)
    require(used == set(review_by) and {k for k,r in review_by.items() if r['category']=='new_route_candidate'} == set(prop_by), 'Unused review rows')
    require(len(train)+len(deferred)==18000 and not ({key(r['text']) for r in train} & forbidden), 'Training contamination')
    return train,held,deferred


def output(path, data):
    if path.exists(): require(path.read_bytes()==data, 'Refusing to overwrite: '+str(path))
    else: path.write_bytes(data)


def jsonl(rows):
    return ''.join(json.dumps(r,ensure_ascii=False,sort_keys=True)+'\n' for r in rows).encode()


def main():
    p=argparse.ArgumentParser(description=__doc__)
    for flag in ('v72','v8e','review','out'): p.add_argument('--'+flag,type=Path,required=True)
    a=p.parse_args()
    inputs={n:load((a.v72 if n.startswith('v72/') else a.v8e).joinpath(n.split('/')[-1]).read_bytes(),h) for n,h in SOURCES.items()}
    with zipfile.ZipFile(a.review) as z:
        reviews,proposals=(load(z.read(n),h) for n,h in REVIEW.items())
    historic=[]
    historic_hashes={}
    for name,count,blob in [('blind_v5.jsonl',30,'3921e8893e5687e894fc05f27b994399f9bbf777'),('dataset_v2.jsonl',600,'3a00794b607c8aa50d3c299d05b596523cc7d40d')]:
        raw=(ROOT/name).read_bytes()
        require(hashlib.sha1(('blob '+str(len(raw))+'\0').encode()+raw).hexdigest()==blob,'Historic corpus changed: '+name)
        historic_hashes[name]=digest(raw)
        rows=[r for r in load(raw) if r['split']!='train']
        require(len(rows)==count,'Unexpected historic count: '+name)
        historic.extend(rows)
    train,held,deferred=build(inputs,reviews,proposals,historic)
    schema=dict(version='v9b-candidate',intents=INTENTS,roles=ROLES,bio=['O']+[p+r for r in ROLES for p in ('B-','I-')],preferences=PREFERENCES,offset_unit='Unicode code points',preference_semantics='legacy effective routing tags, not explicit preferences',unknown='masked')
    data=jsonl(train)
    report=dict(train=len(train),legacy_benchmark=len(held),historic_screen=len(historic),historic_sha256=historic_hashes,deferred=len(deferred),intent_counts=dict(Counter(r['intent'] for r in train)),deferred_reasons=dict(Counter(r['reason'] for r in deferred)),preference_supervised=sum(bool(r['preference_known']) for r in train),entity_supervised=sum(r['entity_supervised'] for r in train),sha256=digest(data),source_sha256=SOURCES,review_sha256=REVIEW,note='Candidate only; no unified validation gold, paraphrase or context audit yet. Never train on legacy_benchmarks.jsonl.')
    a.out.mkdir(parents=True,exist_ok=True)
    for name,content in [('train.jsonl',data),('legacy_benchmarks.jsonl',jsonl(held)),('deferred.jsonl',jsonl(deferred)),('schema.json',(json.dumps(schema,indent=2)+'\n').encode()),('corpus_report.json',(json.dumps(report,indent=2)+'\n').encode())]: output(a.out/name,content)
    print(json.dumps(report,indent=2))


if __name__=='__main__': main()
