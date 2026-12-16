#!/usr/bin/env python3
"""Re-use the frozen V9e.3 bundle; test the V9e.4 policy without inference or Android."""
import argparse
import json
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import zipfile

from evaluate_v9e3 import ROOT, check, linguistic_exact
from verify_v9e2 import fixtures


def standalone():
    kotlinc, java = shutil.which('kotlinc'), shutil.which('java')
    if not kotlinc or not java:
        raise SystemExit('Checks need kotlinc and java on PATH; no Android build is performed.')
    src = ROOT.parents[1] / 'platforms/android/app/src/main/java/com/motogps/android'
    # The guard is JVM-only; prevent unnoticed drift from the live planner.
    planner = (src / 'routing/CircularTourPlanner.kt').read_text(encoding='utf-8')
    limits = tuple(int(re.search(rf'\b{name}\s*=\s*(\d+)', planner)[1])
                   for name in ('MIN_DISTANCE_KM', 'MAX_DISTANCE_KM'))
    if limits != (30, 300):
        raise ValueError(f'Update V9Guard and its boundary tests to match planner limits {limits}')
    main, test = src / 'ai', ROOT / 'kotlin'
    with tempfile.TemporaryDirectory(prefix='v9e4-unit-') as tmp:
        jar, data = Path(tmp) / 'checks.jar', Path(tmp) / 'fixtures.tsv'
        fixtures(data)
        subprocess.run([kotlinc, str(main/'V9Bio.kt'), str(main/'V9Guard.kt'),
                        *(str(test/name) for name in ('V9Checks.kt', 'V9e4Checks.kt', 'V9f1Checks.kt', 'V9Parity.kt')),
                        '-include-runtime', '-d', str(jar)], check=True)
        for name, args in [('V9ChecksKt', []), ('V9e4ChecksKt', []), ('V9f1ChecksKt', []), ('V9ParityKt', [str(data)])]:
            subprocess.run([java, '-cp', str(jar), 'com.motogps.android.ai.' + name, *args], check=True)


def known_preview_agreement(row, pred, detail):
    """Only compare annotated facts, not unlabelled preferences or actual routing.

    One explicit typed loop target is allowed to repair a same-span distance
    role error. The raw neural prediction and metrics remain unchanged.
    """
    actual, oracle = detail['actual'], detail['oracle']
    if row['expected'] != 'PREVIEW' or actual[0] != 'PREVIEW' or oracle[0] != 'PREVIEW':
        return False
    if pred['intent'] != row['intent'] or actual[1:4] != oracle[1:4]:
        return False
    entities = pred['entities']
    if row['intent'] == 'ROUND_TRIP' and actual[3].startswith('TARGET_DISTANCE_KM:'):
        entities = [dict(e, role='DURATION') if e['role'] == 'MAX_EXTRA_DISTANCE' else e for e in entities]
    if row['entity_supervised'] and entities != row['entities']:
        return False
    return set(filter(None, actual[4].split(','))) & set(row['preference_known']) == set(row['preferences'])


def verify(bundle, out, v9f1=False):
    if out.exists():
        raise ValueError('Output exists; choose a fresh report path')
    standalone()
    with tempfile.TemporaryDirectory(prefix='v9e4-report-') as tmp:
        raw_path = Path(tmp) / 'report.json'
        # Same provenance + real-emission BIO/span parity checks as V9e.3.
        check(bundle, raw_path, v9f1=v9f1)
        result = json.loads(raw_path.read_text(encoding='utf-8'))
    with zipfile.ZipFile(bundle) as z:
        records = json.loads(z.read('records.json'))['records']
    validation_exact = sum(linguistic_exact(r['row'], r['pred']) for r in records[:195])
    recovered, agreement = [], 0
    for record, detail in zip(records[195:], result['details'], strict=True):
        row, pred = record['row'], record['pred']
        if row['id'] != detail['id']:
            raise ValueError('Scenario/report identity mismatch')
        passed = known_preview_agreement(row, pred, detail)
        detail['known_policy_preview_agreement'] = passed if row['expected'] == 'PREVIEW' else None
        agreement += passed
        if passed and not detail['linguistic_exact']:
            recovered.append(detail['id'])
    groups = result['groups']
    expected = sum(g['expected_disposition'] for g in groups.values())
    raw_exact = sum(g['linguistic_exact'] for g in groups.values())
    unwanted = sum(g['unwanted_preview'] for g in groups.values())
    result['v9e4'] = dict(validation_raw_known_exact=validation_exact, scenario_raw_known_exact=raw_exact,
        expected_dispositions=expected, known_policy_preview_agreement=agreement,
        unwanted_previews=unwanted, recovered_raw_mismatches=recovered,
        note='Same frozen/logit replay; post-policy agreement on known annotations only, not a neural improvement or a blind estimate. The two recovered previews remain raw mismatches in V9e.3-compatible counters.')
    result['v9e4']['acceptance_passed'] = (result['parity'] == 243 and validation_exact == 167 and raw_exact == 41
        and expected == 48 and agreement == 28 and unwanted == 0)
    if v9f1:
        result['policy']='V9f.1'
    with out.open('x', encoding='utf-8') as f:
        json.dump(result, f, ensure_ascii=False, indent=2)
    print(json.dumps(result['v9e4'], ensure_ascii=False, indent=2))
    if not result['v9e4']['acceptance_passed']:
        raise SystemExit('Frozen V9e.4 acceptance gate failed; inspect report.')


if __name__ == '__main__':
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--bundle', type=Path, required=True)
    p.add_argument('--out', type=Path, required=True)
    p.add_argument('--v9f1', action='store_true')
    args = p.parse_args()
    verify(args.bundle, args.out, args.v9f1)
