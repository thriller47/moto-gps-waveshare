#!/usr/bin/env python3
"""Standalone Kotlin/JVM unit checks and exact synthetic Python parity; no Android build."""
import argparse
from pathlib import Path
import random
import shutil
import subprocess
import tempfile

from v9_bio import viterbi


def fixtures(path):
    roles = 'DESTINATION WAYPOINT STOP_LOCATION DURATION REJECTED_LOCATION STOP_TIME STOP_DISTANCE STOP_HALF STOP_SOON MAX_EXTRA_TIME MAX_EXTRA_DISTANCE STOP_NAME STOP_NUMBER PREVIOUS_PLACE'.split()
    labels = ['O'] + [p+r for r in roles for p in ('B-', 'I-')]
    rng = random.Random(47)
    with path.open('w', encoding='utf-8') as f:
        for case in range(500):
            length = rng.randrange(1, 39)
            offsets = [(0,0)] + [(i*2,i*2+1) for i in range(length)] + [(0,0)]
            if case % 5 == 0 and length > 2:
                offsets[2] = offsets[1]
            if case % 7 == 0 and length > 2:
                offsets[2] = (0,0)
            rows = [[rng.randrange(-5,6) if case % 2 else rng.random()*10-5 for _ in labels] for _ in offsets]
            expected = viterbi(rows,offsets,labels)
            f.write('\t'.join([','.join(labels),';'.join(f'{a}:{b}' for a,b in offsets),
                              ';'.join(','.join(map(str,row)) for row in rows),','.join(expected)])+'\n')


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--repo', type=Path, default=Path(__file__).resolve().parents[2])
    a = p.parse_args()
    kotlinc, java = shutil.which('kotlinc'), shutil.which('java')
    if not kotlinc or not java:
        raise SystemExit('Standalone checks need kotlinc and java on PATH; no Android build is performed.')
    main = a.repo/'platforms/android/app/src/main/java/com/motogps/android/ai'
    test = a.repo/'scripts/offline_nlu/kotlin'
    with tempfile.TemporaryDirectory(prefix='v9e2-') as tmp:
        jar = Path(tmp)/'checks.jar'
        data = Path(tmp)/'fixtures.tsv'
        fixtures(data)
        subprocess.run([kotlinc, str(main/'V9Bio.kt'), str(main/'V9Guard.kt'), str(test/'V9Checks.kt'),
                        str(test/'V9Parity.kt'), '-include-runtime', '-d', str(jar)], check=True)
        subprocess.run([java, '-cp', str(jar), 'com.motogps.android.ai.V9ChecksKt'], check=True)
        subprocess.run([java, '-cp', str(jar), 'com.motogps.android.ai.V9ParityKt', str(data)], check=True)


if __name__ == '__main__': main()
