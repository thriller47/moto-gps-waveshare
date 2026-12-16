"""Deterministic nested corpus reductions, without new text or labels."""
import argparse
from collections import Counter, defaultdict
from hashlib import sha256
import heapq
import json
from pathlib import Path

from audit_v9f import frozen, VALID
from build_unified_v9 import digest, jsonl, key, load, output, require, SOURCES
from prepare_unified_v9b1 import skeleton
from prepare_v9d1 import PILOT
from v9f2 import audit as holdout_audit

SIZES = (10000, 12000)
SEED = 'v9f3-47'
PINS = {
    10000: '00e36ea607c426083ec0ae7598fba6a7f6d78fdf8f6a91d79a15119595d0cfc1',
    12000: '9c1440a7071d1f040b88d4131db872b8cd94e61307a3b761c6b43bae568c3b96',
}


def group(row):
    return row['source'], row['intent']


def signature(row):
    return (tuple(e['role'] for e in row['entities']), tuple(sorted(row['preferences'] or [])),
            tuple(sorted(row['preference_known'])), row['entity_supervised'])


def stratum(row):
    return '|'.join(group(row))


def tie(row):
    return sha256((SEED + ':' + row['id']).encode()).hexdigest()


def coverage(rows):
    return dict(rows=len(rows), source=Counter(r['source'] for r in rows),
                intent=Counter(r['intent'] for r in rows), stratum=Counter(map(stratum, rows)),
                patterns=len({skeleton(r) for r in rows}),
                annotated_patterns=len({(group(r), skeleton(r), signature(r)) for r in rows}),
                families=len({(group(r), r['source_family']) for r in rows}),
                signatures=len({(group(r), signature(r)) for r in rows}),
                roles=Counter(e['role'] for r in rows for e in r['entities']),
                distinct_entity_values=len({(e['role'], key(e['text'])) for r in rows for e in r['entities']}),
                review=Counter(r['review_category'] for r in rows if r['review_category']),
                positive=Counter(p for r in rows for p in (r['preferences'] or [])),
                negative=Counter(p for r in rows for p in r['preference_known'] if p not in (r['preferences'] or [])))


def mandatory(rows):
    positive = Counter(p for r in rows for p in (r['preferences'] or []))
    negative = Counter(p for r in rows for p in r['preference_known'] if p not in (r['preferences'] or []))
    reviews = Counter(r['review_category'] for r in rows if r['review_category'])
    rare_sig = Counter((group(r), signature(r)) for r in rows)
    return {r['id'] for r in rows if
            r['source']=='v9b1-authored'
            or '/contrast/' in r['source_family']
            or r['id'].startswith(('v72:v71-', 'v72:v72-'))
            or rare_sig[group(r), signature(r)] <= 5
            or (r['review_category'] and reviews[r['review_category']] <= 20)
            or any(positive[p] <= 120 for p in (r['preferences'] or []))
            or any(negative[p] <= 50 for p in r['preference_known'] if p not in (r['preferences'] or []))}


def allocate(counts, floors, size):
    """Integer proportional quotas with a minimum protected count in each bucket."""
    require(sum(floors.values()) <= size <= sum(counts.values()), 'Impossible quota')
    require(all(0 <= floors[k] <= n for k,n in counts.items()), 'Invalid protected count')
    total = sum(counts.values())
    result = dict(floors)
    # Pick the largest deficit relative to the proportional target.
    heap = [(result[k]*total-size*n,k) for k,n in counts.items() if result[k]<n]
    heapq.heapify(heap)
    for _ in range(size-sum(result.values())):
        _,k=heapq.heappop(heap)
        result[k]+=1
        if result[k]<counts[k]:
            heapq.heappush(heap,(result[k]*total-size*counts[k],k))
    return result


def rank(rows, protected):
    """Prefix preserves protected rows and every family and supervision signature.
    Remaining rows are interleaved by current frequency of their annotated pattern.
    """
    by_id={r['id']:r for r in rows}
    keys={r['id']:(skeleton(r),signature(r)) for r in rows}
    # Prefer entity values that are less frequent in this intent/source.
    value_counts=Counter((e['role'],key(e['text'])) for r in rows for e in r['entities'])
    def priority(r):
        return (min((value_counts[e['role'],key(e['text'])] for e in r['entities']),default=0),tie(r))
    ordered=sorted(rows,key=priority)
    picked=[]; used=set(); seen=Counter()
    def take(r):
        if r['id'] not in used:
            used.add(r['id']);picked.append(r);seen[keys[r['id']]]+=1
    for r in ordered:
        if r['id'] in protected:take(r)
    for dimension in (lambda r:r['source_family'],signature):
        have={dimension(r) for r in picked}
        for r in ordered:
            k=dimension(r)
            if k not in have:
                take(r);have.add(k)
    floor=len(picked)
    bins=defaultdict(list)
    for r in reversed(ordered):
        if r['id'] not in used:bins[keys[r['id']]].append(r)
    heap=[(seen[k],priority(v[-1]),k) for k,v in bins.items()]
    heapq.heapify(heap)
    while heap:
        _,_,k=heapq.heappop(heap)
        take(bins[k].pop())
        if bins[k]:heapq.heappush(heap,(seen[k],priority(bins[k][-1]),k))
    require(len(picked)==len(by_id), 'Lost or duplicate rows')
    return picked,floor


def select(rows, sizes=SIZES, formats=None):
    formats = formats or {}
    require(len({r['id'] for r in rows})==len(rows), 'Duplicate IDs')
    require(len({key(r['text']) for r in rows})==len(rows), 'Duplicate text')
    protected=mandatory(rows)
    groups=defaultdict(list)
    for r in rows:groups[group(r)].append(r)
    ranks={k:rank(b,protected) for k,b in groups.items()}
    def bucket(r):
        return formats.get(r['id'],'unknown'), signature(r), r['review_category'] or ''
    subranks={}
    subfloors={}
    for k,(b,f) in ranks.items():
        parts=defaultdict(list)
        for i,r in enumerate(b):
            sub=bucket(r)
            parts[sub].append(r)
            subfloors[k,sub]=subfloors.get((k,sub),0)+(i<f)
        subranks[k]=parts
    counts={k:len(b) for k,b in groups.items()}
    floors={k:f for k,(_,f) in ranks.items()}
    source_counts=Counter(r['source'] for r in rows)
    source_floors={s:sum(f for (src,_),f in floors.items() if src==s) for s in source_counts}
    base_coverage=coverage(rows)
    results={}
    for size in sorted(sizes):
        source_targets=allocate(source_counts,source_floors,size)
        targets={}
        for src,n in source_targets.items():
            targets.update(allocate({k:v for k,v in counts.items() if k[0]==src},
                                    {k:v for k,v in floors.items() if k[0]==src},n))
        ids=set()
        for k,parts in subranks.items():
            format_counts=Counter()
            format_floors=Counter()
            for sub,b in parts.items():
                format_counts[sub[0]]+=len(b)
                format_floors[sub[0]]+=subfloors[k,sub]
            subtargets={}
            for fmt,n in allocate(format_counts,format_floors,targets[k]).items():
                subtargets.update(allocate({sub:len(b) for sub,b in parts.items() if sub[0]==fmt},
                                           {sub:subfloors[k,sub] for sub in parts if sub[0]==fmt},n))
            for sub,n in subtargets.items():
                ids.update(r['id'] for r in parts[sub][:n])
                subfloors[k,sub]=n
        selected=[r for r in rows if r['id'] in ids]
        require(len(selected)==size and protected <= ids, 'Selection failed')
        c=coverage(selected)
        c['v72_format']=Counter(formats[r['id']] for r in selected if r['id'] in formats)
        for k in ('families','signatures'):
            require(c[k]==base_coverage[k], 'Coverage lost: '+k)
        for k in ('roles','positive','negative','review'):
            require(set(c[k])==set(base_coverage[k]), 'Label coverage lost: '+k)
        results[size]=(selected,c)
        floors=targets
        source_floors=source_targets
    return results,dict(protected=len(protected),minimum=sum(f for _,f in ranks.values()),original=dict(base_coverage,v72_format=Counter(formats.values())))


def prepare(work, out, personal=None, v72_dataset=None):
    train=frozen(work/'pilot-v9b1/train.jsonl',PILOT['train.jsonl'])
    valid=frozen(work/'validation-v9d1/validation.jsonl',VALID)
    # No holdout predictions/text used to rank rows. Check only for leakage
    # of the frozen parent; its exact subsets necessarily inherit isolation.
    isolation=holdout_audit(work,personal)
    path=v72_dataset or work.parent/'v72/dataset.jsonl'
    original={r['id']:r for r in load(path.read_bytes(),SOURCES['v72/dataset.jsonl']) if r['split']=='train'}
    formats={}
    for r in train:
        if r['source']=='v72':
            old=original[r['id'].split(':',1)[1]]
            require(old['text']==r['text'] and old['format'] in ('stt','natural'),'V7.2 source mismatch')
            formats[r['id']]=old['format']
    datasets,report=select(train,formats=formats)
    report.update(seed=SEED,train_sha256=PILOT['train.jsonl'][0],validation_sha256=VALID[0],
                  isolation=isolation,candidates={})
    files={}
    for size,(rows,stats) in datasets.items():
        data=jsonl(rows)
        require(digest(data)==PINS[size], 'Frozen reduction digest mismatch')
        report['candidates'][str(size)]=dict(stats,sha256=digest(data))
        files[out/str(size)/'train.jsonl']=data
    files[out/'report.json']=(json.dumps(report,indent=2,sort_keys=True)+'\n').encode()
    for path,data in files.items():
        require(not path.exists() or path.read_bytes()==data, 'Existing output differs: '+str(path))
    for path,data in files.items():
        path.parent.mkdir(parents=True,exist_ok=True)
        output(path,data)
    return report


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--work',type=Path,required=True)
    p.add_argument('--out',type=Path,required=True)
    p.add_argument('--personal',type=Path)
    p.add_argument('--v72-dataset',type=Path,help='Defaults to ../v72/dataset.jsonl relative to --work')
    a=p.parse_args()
    report=prepare(a.work,a.out,a.personal,a.v72_dataset)
    print(json.dumps({k:{'rows':v['rows'],'patterns':v['patterns'],'source':v['source'],'sha256':v['sha256']}
                      for k,v in report['candidates'].items()},indent=2))
