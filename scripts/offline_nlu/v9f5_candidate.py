"""Frozen V9f.4 12k-matched checkpoint identity, from the received report."""
from build_unified_v9 import require
from prepare_v9f3 import PINS

CHECKPOINT_12K = '13ce8599c3f277f963cf034323c094e98b738676cec137481ab01dd61f1175df'
REPORT_12K = 'a4acd139c6671b3219fff625fc98877f2010d57d949871a936e133202de4d042'
TRAIN_12K = PINS[12000]
DIRECTORY = 'train-v9f4-12k-matched'


def verify(root, report, meta, file_hash):
    require(file_hash(root/'training-report.json')==REPORT_12K, 'Reduced report digest mismatch')
    require(report['metadata']==meta and report['variant']==meta['variant']=='B'
            and meta['experiment']=='v9f4-reduced' and meta['reduced_size']==12000 and meta['budget']=='matched'
            and meta['total_updates']==3327 and meta['validation_updates']==[1109,2218,3327]
            and report['best_epoch']==2 and report['best_update']==2218
            and report['best_checkpoint_sha256']==file_hash(root/'best.pt')==CHECKPOINT_12K,
            'Reduced checkpoint provenance mismatch')
