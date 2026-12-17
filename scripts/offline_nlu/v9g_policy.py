"""Frozen STT-normalized V9f.2 comparison, distinct from historical raw bundles."""
from build_unified_v9 import require, jsonl, digest
from prepare_v9g1 import normalized, TRAIN_SHA, NORMALIZED_VAL_SHA
from v9f5_candidate import CHECKPOINT_12K, TRAIN_12K
from v9g2_candidate import CHECKPOINT as G2_CHECKPOINT
from evaluate_v9e3 import CHECKPOINT, VALIDATION
from prepare_v9d1 import PILOT

NORMALIZED_SCENARIOS_SHA = 'd6f0c0fe4a74058daae9c8b42eb5d0284efdf5c4ace20503d401e5104e1a4e55'

# Checkpoint, training pin, validation pin, source directories.
SPECS = {
    'baseline': (CHECKPOINT, PILOT['train.jsonl'][0], VALIDATION, 'pilot-v9b1', 'validation-v9d1'),
    '12k': (CHECKPOINT_12K, TRAIN_12K, VALIDATION, 'reduced-v9f3/12000', 'validation-v9d1'),
    'v9g2': (G2_CHECKPOINT, TRAIN_SHA, NORMALIZED_VAL_SHA, 'candidate-v9g1', 'candidate-v9g1'),
}


def policy_rows(rows, kind, v9f2, personal_path=None, reduced12k=False):
    if kind is None:
        return rows
    require(kind in SPECS and v9f2 and personal_path is None and not reduced12k,
            'Normalized comparison requires --v9f2 and exactly one checkpoint')
    nr=[normalized(r) for r in rows]
    require(len(nr)==72 and len({r['text'] for r in nr})==64,
            'Normalization changed scenario/state-pair identity')
    require(digest(jsonl(nr))==NORMALIZED_SCENARIOS_SHA, 'Normalized scenario pin drift')
    return nr


def bundle_identity(kind, rows):
    return dict(model=kind, input_view='normalized',
                normalized_scenario_sha256=digest(jsonl(rows)))
