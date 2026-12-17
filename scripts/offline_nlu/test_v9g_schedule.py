"""Pure checks for the matched normalized experiment and evaluator identity."""
import copy
import hashlib
import json
from pathlib import Path
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch

from evaluate_v9g1 import checkpoint_identity
from prepare_v9g1 import TRAIN_SHA, NORMALIZED_VAL_SHA
from v9f4_schedule import slices, validation_updates
from v9g_schedule import experiment_for_args, normalized_train_spec, schedule_fields, verify_checkpoint_metadata


def args(**overrides):
    defaults = dict(v9g1=False, v9g2=True, reduced_size=None, budget='matched',
                    mode='train', variant='B', validation_dir=None)
    defaults.update(overrides)
    return SimpleNamespace(**defaults)


def metadata(experiment):
    meta = schedule_fields(experiment,4000,'matched' if experiment=='v9g2' else 'epochs')
    meta.update(variant='B', source_checkpoint='v72', initial_head_sha256='heads', epochs=3,
                data_sha256={'train.jsonl':TRAIN_SHA,'validation.jsonl':NORMALIZED_VAL_SHA},
                seed=47,batch=8,accumulation=2,encoder_lr=2e-5,head_lr=1e-4,
                weight_decay=.01,validation_count=195)
    return meta


class NormalizedScheduleTest(unittest.TestCase):
    def test_preserve_g1_and_pin_g2(self):
        self.assertEqual(experiment_for_args(args()),'v9g2')
        self.assertEqual(normalized_train_spec(args()),(TRAIN_SHA,4000))
        g1=args(v9g1=True,v9g2=False,budget='epochs')
        self.assertEqual(normalized_train_spec(g1),(TRAIN_SHA,4000))
        self.assertEqual(normalized_train_spec(args(mode='smoke',variant=None)),(TRAIN_SHA,4000))
        self.assertIsNone(experiment_for_args(args(v9g2=False)))
        first=metadata('v9g1')
        second=metadata('v9g2')
        self.assertEqual(first['validation_updates'],[250,500,750])
        self.assertEqual(second['validation_updates'],validation_updates(12000,'matched'))
        self.assertEqual(second['validation_updates'],[1109,2218,3327])
        self.assertEqual((first['warmup_updates'],second['warmup_updates']),(75,332))
        self.assertEqual((second['data_passes_touched'],second['data_pass_equivalents']),(14,13.308))
        # Training identity changes only for the schedule/experiment.
        changing={'experiment','budget','validation_updates','warmup_updates','total_updates',
                  'data_passes_touched','data_pass_equivalents'}
        self.assertEqual({k for k in first if first[k]!=second[k]},changing)

    def test_incompatible_arguments(self):
        for bad in (dict(v9g1=True),dict(budget='epochs'),dict(variant='A'),
                    dict(reduced_size=12000),dict(validation_dir=Path('/other')),
                    dict(v9g1=True,v9g2=False,budget='matched')):
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                normalized_train_spec(args(**bad))
        with self.assertRaises(ValueError): schedule_fields('v9g2',3999,'matched')
        with self.assertRaises(ValueError): schedule_fields('v9g2',4000,'epochs')

    def test_matched_windows_cover_each_group_without_replay(self):
        chunks=[(p,i) for a,b in [(0,1109),(1109,2218),(2218,3327)]
                for p,l,r in slices(4000,a,b) for i in range(l,r)]
        self.assertEqual(chunks,[(i//250+1,i%250) for i in range(3327)])
        self.assertEqual(chunks[1108:1110],[(5,108),(5,109)])
        self.assertEqual(chunks[2217:2219],[(9,217),(9,218)])
        self.assertEqual(chunks[-1],(14,76))

    def test_wrong_report_or_schedule_rejected(self):
        first=metadata('v9g1')
        second=metadata('v9g2')
        report=dict(best_epoch=2,best_update=2218)
        verify_checkpoint_metadata('v9g2',second,report)
        with self.assertRaises(ValueError):verify_checkpoint_metadata('v9g2',first,report)
        with self.assertRaises(ValueError):verify_checkpoint_metadata('v9g1',second,report)
        for k,bad in [('data_sha256',{}),('seed',48),('batch',16),('head_lr',2e-4),
                      ('normalization','raw'),('total_updates',750),('warmup_updates',75),
                      ('data_pass_equivalents',3.0)]:
            changed=copy.deepcopy(second); changed[k]=bad
            with self.subTest(field=k),self.assertRaises(ValueError):
                verify_checkpoint_metadata('v9g2',changed,report)
        for wrong in [dict(best_epoch=2,best_update=500),dict(best_epoch=4,best_update=3327)]:
            with self.assertRaises(ValueError):verify_checkpoint_metadata('v9g2',second,wrong)

    def test_evaluator_checkpoint_directory_hash_and_metadata(self):
        with tempfile.TemporaryDirectory() as tmp:
            work=Path(tmp)
            for exp,step in [('v9g1',750),('v9g2',3327)]:
                path=work/f'train-{exp}';path.mkdir()
                (path/'best.pt').write_bytes(exp.encode())
                digest=lambda p: hashlib.sha256(p.read_bytes()).hexdigest()
                meta=metadata(exp)
                report=dict(variant='B',metadata=meta,best_epoch=3,best_update=step,
                            best_checkpoint_sha256=digest(path/'best.pt'))
                (path/'metadata.json').write_text(json.dumps(meta))
                (path/'training-report.json').write_text(json.dumps(report))
                if exp=='v9g2':
                    # The synthetic checkpoint must never pass the real frozen pin.
                    with self.assertRaises(ValueError):
                        checkpoint_identity(work,exp,digest,'heads','v72')
                    with patch('v9g2_candidate.REPORT',digest(path/'training-report.json')), patch('v9g2_candidate.CHECKPOINT',digest(path/'best.pt')):
                        self.assertEqual(checkpoint_identity(work,exp,digest,'heads','v72')[0],path)
                else:
                    self.assertEqual(checkpoint_identity(work,exp,digest,'heads','v72')[0],path)
            path=work/'train-v9g2'
            (path/'best.pt').write_bytes(b'wrong')
            with self.assertRaises(ValueError): checkpoint_identity(work,'v9g2',digest,'heads','v72')


if __name__=='__main__':unittest.main()
