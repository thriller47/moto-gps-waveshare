import unittest
from pathlib import Path
from types import SimpleNamespace
from train_motonlu_v9 import validation_source, VALIDATION_SHA, VALIDATION_COUNT


class ValidationSourceTests(unittest.TestCase):
    def setUp(self):
        self.pilot=Path('/pilot')
        self.expanded=Path('/expanded')
        self.files={'validation.jsonl':('pilot-hash',45)}

    def test_smoke_uses_pilot(self):
        a=SimpleNamespace(mode='smoke',pilot=self.pilot,validation_dir=None)
        self.assertEqual(validation_source(a,self.files),(self.pilot/'validation.jsonl','pilot-hash',45))

    def test_training_uses_expanded_pin(self):
        a=SimpleNamespace(mode='train',pilot=self.pilot,validation_dir=self.expanded)
        self.assertEqual(validation_source(a,self.files),(self.expanded/'validation.jsonl',VALIDATION_SHA,VALIDATION_COUNT))
        self.assertEqual(VALIDATION_COUNT,195)

    def test_no_pilot_fallback(self):
        a=SimpleNamespace(mode='train',pilot=self.pilot,validation_dir=None)
        with self.assertRaises(ValueError):
            validation_source(a,self.files)

    def test_smoke_rejects_expanded_override(self):
        a=SimpleNamespace(mode='smoke',pilot=self.pilot,validation_dir=self.expanded)
        with self.assertRaises(ValueError):
            validation_source(a,self.files)


if __name__=='__main__': unittest.main()
