"""Fixed training identities for the two normalized 4k experiments."""
from build_unified_v9 import require
from prepare_v9g1 import TRAIN_SHA, NORMALIZED_VAL_SHA
from audit_v9f import VALID
from v9f4_schedule import EFFECTIVE_BATCH, validation_updates

ROWS = 4000
SPECS = {
    'v9g1': ('epochs', (250, 500, 750), 75),
    'v9g2': ('matched', (1109, 2218, 3327), 332),
}


def experiment_for_args(a):
    g1 = getattr(a, 'v9g1', False)
    g2 = getattr(a, 'v9g2', False)
    require(not (g1 and g2), 'Choose only one normalized experiment')
    return 'v9g2' if g2 else 'v9g1' if g1 else None


def normalized_train_spec(a):
    experiment = experiment_for_args(a)
    require(experiment in SPECS, 'Missing normalized experiment')
    budget, _, _ = SPECS[experiment]
    require(a.reduced_size is None and a.budget == budget and
            (a.mode == 'smoke' or a.variant == 'B'),
            f'{experiment} requires its pinned {budget} schedule and encoder B')
    require(a.validation_dir is None, 'Normalized experiment uses pinned validation only')
    return TRAIN_SHA, ROWS


def schedule_fields(experiment, rows, budget):
    expected_budget, expected_updates, expected_warmup = SPECS[experiment]
    require(rows == ROWS and budget == expected_budget, 'Normalized schedule mismatch')
    updates = validation_updates(rows, budget)
    total = updates[-1]
    warmup = int(.1 * total)
    require(tuple(updates) == expected_updates and warmup == expected_warmup,
            'Normalized schedule pin drift')
    per_pass = rows // EFFECTIVE_BATCH
    return dict(experiment=experiment, reduced_size=rows, budget=budget,
                validation_updates=updates, warmup_updates=warmup, total_updates=total,
                data_pass_updates=per_pass, data_passes_touched=(total+per_pass-1)//per_pass,
                data_pass_equivalents=total/per_pass,
                normalization='stt_normalize.py:NluText-compatible',
                original_validation_sha256=VALID[0])


def verify_checkpoint_metadata(experiment, meta, report):
    budget = SPECS[experiment][0]
    expected = schedule_fields(experiment, ROWS, budget)
    expected.update(data_sha256={'train.jsonl': TRAIN_SHA, 'validation.jsonl': NORMALIZED_VAL_SHA},
                    seed=47, batch=8, accumulation=2, encoder_lr=2e-5, head_lr=1e-4,
                    weight_decay=.01, validation_count=VALID[1])
    require(all(meta.get(k) == v for k,v in expected.items()),
            f'{experiment} identity mismatch')
    stage = report.get('best_epoch')
    require(type(stage) is int and stage in (1,2,3) and
            report.get('best_update') == expected['validation_updates'][stage-1],
            f'{experiment} selection mismatch')
