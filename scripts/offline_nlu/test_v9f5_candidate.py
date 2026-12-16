"""Frozen candidate identity and runner compatibility, with no neural inference."""
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
import zipfile

from evaluate_v9e5 import load_bundle, write_bundle
from test_evaluate_v9e5 import synthetic_bundle
from v9f5_candidate import CHECKPOINT_12K, TRAIN_12K, REPORT_12K, verify


class CandidateTest(unittest.TestCase):
    def test_provenance(self):
        path=Path('candidate')
        meta=dict(variant='B',experiment='v9f4-reduced',reduced_size=12000,budget='matched',
                  total_updates=3327,validation_updates=[1109,2218,3327])
        r=dict(metadata=meta,variant='B',best_epoch=2,best_update=2218,best_checkpoint_sha256=CHECKPOINT_12K)
        hashes={'training-report.json':REPORT_12K,'best.pt':CHECKPOINT_12K}
        verify(path,r,meta,lambda p:hashes[p.name])
        with self.assertRaisesRegex(ValueError,'provenance'):
            verify(path,dict(r,best_epoch=3),meta,lambda p:hashes[p.name])
        with self.assertRaisesRegex(ValueError,'digest'):
            verify(path,r,meta,lambda p:'wrong')

    def test_bundle_pin_isolation(self):
        with TemporaryDirectory() as tmp:
            src,dest=Path(tmp)/'old.zip',Path(tmp)/'new.zip'
            synthetic_bundle(src,v9f2=True)
            data,lines=load_bundle(src,allow_synthetic=True,v9f2=True)
            with self.assertRaisesRegex(ValueError,'provenance'):
                load_bundle(src,allow_synthetic=True,v9f2=True,reduced12k=True)
            data.update(checkpoint=CHECKPOINT_12K,train=TRAIN_12K)
            write_bundle(dest,data,lines)
            with self.assertRaisesRegex(ValueError,'provenance'):
                load_bundle(dest,allow_synthetic=True,v9f2=True)
            with self.assertRaisesRegex(ValueError,'Not a real emission'):
                load_bundle(dest,v9f2=True,reduced12k=True)
            self.assertEqual(len(load_bundle(dest,allow_synthetic=True,v9f2=True,reduced12k=True)[1]),72)


if __name__=='__main__':
    unittest.main()
