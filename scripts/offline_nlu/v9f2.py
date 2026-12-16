"""Frozen V9f.2 holdout. No checkpoint selection or training."""
from collections import Counter
from build_unified_v9 import key, load, require
from prepare_unified_v9b1 import skeleton
from prepare_v9d1 import PILOT, LEGACY_SHA, HISTORIC

PIN = '0baad8ba9d4c9a0bd4dd3a96c83836a72a4e6570168b9ea199df858691264ca1'
DEFERRED = 'fb2b9b54fb10643366517dcc2049a8ebbd8d05fee7e96d8e08110b64141165f9'


def disjoint(rows, other, label):
    texts = {key(r['text']) for r in other}
    patterns = {skeleton(r) for r in other}
    for r in rows:
        require(key(r['text']) not in texts, f"{label} text overlap at {r['id']}")
        require(skeleton(r) not in patterns, f"{label} pattern overlap at {r['id']}")


def audit(work, personal=None):
    from evaluate_v9e5 import ROOT, suite, cases, old_cases, TRAIN, VALIDATION
    raw, old = suite(v9f2=True)
    rows = cases(raw.decode(), v9f2=True)
    pilot = work/'pilot-v9b1'
    base = work/'candidate-v9b'
    data = {
        'train': load((pilot/'train.jsonl').read_bytes(), TRAIN),
        'validation': load((work/'validation-v9d1/validation.jsonl').read_bytes(), VALIDATION),
        'challenge': load((pilot/'challenge.jsonl').read_bytes(), PILOT['challenge.jsonl'][0]),
        'v9e3': old_cases(old.decode()), 'v9e5': cases(suite()[0].decode()),
    }
    for name, pin in [('legacy_benchmarks', LEGACY_SHA), ('deferred', DEFERRED)]:
        data[name] = [r['row'] for r in load((base/(name+'.jsonl')).read_bytes(), pin)]
    for name, (pin, _) in HISTORIC.items():
        data[name] = load((ROOT/name).read_bytes(), pin)
    if personal:
        data['private'] = cases(suite(personal)[0].decode(), True)
    for name, other in data.items():
        disjoint(rows, other, name)
    return dict(suite=PIN, scenarios=len(rows), distinct=len({r['text'] for r in rows}),
                expected=Counter(r['expected'] for r in rows),
                checked={k:len(v) for k,v in data.items()})


def metrics(details):
    first = {d['text']:d for d in details if d['group']!='state'}
    pairs = [d for d in details if d['group']=='state']
    require(len(first)==64 and len({d['text'] for d in pairs})==len(pairs)==8, 'Missing pair')
    def passed(d):
        g = d['guard']
        return g['disposition']==d['expected'] and (d['expected']!='PREVIEW' or g['known_preview_agreement'])
    return dict(sha256=PIN, pair_count=len(pairs),
                both_states_correct=sum(passed(d) and passed(first[d['text']]) for d in pairs),
                semantic_correct=sum(passed(d) for d in details),
                by_intent={i:dict(total=len(group), correct=sum(map(passed,group)))
                           for i in sorted({d['gold']['intent'] for d in details})
                           for group in [[d for d in details if d['gold']['intent']==i]]})


if __name__ == '__main__':
    import argparse
    import json
    from pathlib import Path
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--work', type=Path, required=True)
    p.add_argument('--personal', type=Path)
    args = p.parse_args()
    print(json.dumps(audit(args.work, args.personal), indent=2))
