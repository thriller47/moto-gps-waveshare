"""Frozen V9g.2 identity from the received best-stage training report."""
from build_unified_v9 import require
from prepare_v9g1 import TRAIN_SHA, NORMALIZED_VAL_SHA
from v9g_schedule import verify_checkpoint_metadata

CHECKPOINT = '9683491e435bf3a76f9f93bba4af8617ded142459464082ddf7a788d6c728ef7'
REPORT = '00338fad734d339079dc402a51a21a4f2a59ef0fee67a5feefa2ad0b8347cc84'
DIRECTORY = 'train-v9g2'


def verify(root, report, meta, file_hash):
    verify_checkpoint_metadata('v9g2',meta,report)
    require(file_hash(root/'training-report.json')==REPORT and report['metadata']==meta
            and report['best_epoch']==3 and report['best_update']==3327
            and file_hash(root/'best.pt')==report['best_checkpoint_sha256']==CHECKPOINT,
            'Frozen V9g.2 checkpoint/report mismatch')
