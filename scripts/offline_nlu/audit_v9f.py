"""Read-only V9f corpus diagnostics. Output is aggregate JSON, never utterances."""
import argparse
from collections import Counter, defaultdict
import json
from pathlib import Path
import re

from build_unified_v9 import key, load, require
from prepare_unified_v9b1 import skeleton
from prepare_v9d1 import PILOT

VALID = ('a255c864459ac489d7ea2a2deee557a4c719840095d39a09e0a782344cb9eb93', 195)
CUES = {
    'andiamo': 'andiamo', 'andrei': 'andrei', 'anzi': 'anzi',
    'invece_di': 'invece di', 'invece_che': 'invece che',
    'removal': 'non passiamo piu', 'skip': 'saltiamo',
    'highway': 'autostrada', 'all_highway': 'tutta autostrada',
    'direction': 'verso (?:nord|sud|est|ovest)',
    'distance': '(?:km|chilometri|chilometro)', 'beach': 'spiaggia',
    'beer': 'birra', 'near': 'vicino a',
}


def frozen(path, spec):
    sha, count = spec
    rows = load(path.read_bytes(), sha)
    require(len(rows) == count, 'Unexpected row count')
    return rows


def summarize(rows):
    return dict(rows=len(rows), patterns=len({skeleton(r) for r in rows}),
                intents=Counter(r['intent'] for r in rows),
                roles=Counter('+'.join(e['role'] for e in r['entities']) or 'none'
                              for r in rows if r['entity_supervised']),
                positives=Counter(p for r in rows for p in r['preferences'] or []),
                known=Counter(p for r in rows for p in r['preference_known']))


def pref_conflict(rows):
    # Unknown preference labels supply no evidence in either direction.
    seen = defaultdict(set)
    for r in rows:
        for p in r['preference_known']:
            seen[p].add(p in (r['preferences'] or []))
    return any(len(values) > 1 for values in seen.values())


def cap_sensitivity(train):
    """Count only. A blind cap can change domain mix and erase slot diversity."""
    counts = Counter((r.get('source', 'unknown'), skeleton(r), r['intent'],
                      tuple(e['role'] for e in r['entities']),
                      tuple(sorted(r['preferences'] or [])), tuple(sorted(r['preference_known'])))
                     for r in train)
    result = {}
    for cap in (None, 1, 2, 3, 5):
        sources = Counter()
        for signature, n in counts.items():
            sources[signature[0]] += min(n, cap) if cap else n
        result[str(cap or 'uncapped')] = dict(total=sum(sources.values()), sources=sources)
    return result


def audit(train, valid):
    groups = defaultdict(list)
    norm = [key(r['text']) for r in train]
    for r in train:
        groups[skeleton(r)].append(r)
    cues = {}
    for name, expr in CUES.items():
        match = re.compile(r'\b(?:' + expr + r')\b').search
        cues[name] = summarize([r for r, text in zip(train, norm) if match(text)])
    fuel = [r for r, text in zip(train, norm) if ' vicino a ' in ' ' + text + ' '
            and 'POI_FUEL' in (r['preferences'] or [])]
    return dict(
        train=len(train), validation=len(valid), patterns=len(groups),
        cap_sensitivity=cap_sensitivity(train),
        normalized_duplicates=len(train)-len(set(norm)),
        validation_text_overlap=len(set(norm) & {key(r['text']) for r in valid}),
        validation_pattern_overlap=len(groups.keys() & {skeleton(r) for r in valid}),
        mixed_intent_patterns=sum(len({r['intent'] for r in rows}) > 1 for rows in groups.values()),
        mixed_known_preference_patterns=sum(pref_conflict(rows) for rows in groups.values()),
        mixed_role_patterns=sum(len({tuple(e['role'] for e in r['entities'])
                                     for r in rows if r['entity_supervised']}) > 1
                                for rows in groups.values()),
        cues=cues, fuel_near=summarize(fuel),
        fuel_near_local=sum(r['intent']=='NEW_ROUTE' and 'SERVICE_ALONG_ROUTE' in r['preference_known']
                            and 'SERVICE_ALONG_ROUTE' not in r['preferences'] for r in fuel),
        three_vias=summarize([r for r in train if r['intent']=='NEW_ROUTE'
                              and sum(e['role']=='WAYPOINT' for e in r['entities']) == 3]),
        by_intent={i: summarize([r for r in train if r['intent']==i])
                   for i in sorted({r['intent'] for r in train})})


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--work', type=Path, required=True)
    root = parser.parse_args().work
    train = frozen(root/'pilot-v9b1/train.jsonl', PILOT['train.jsonl'])
    valid = frozen(root/'validation-v9d1/validation.jsonl', VALID)
    print(json.dumps(audit(train, valid), indent=2, sort_keys=True))
