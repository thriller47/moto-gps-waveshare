"""No inference. Check holdout isolation, fixture validation and paired scoring."""
from collections import Counter
import tempfile
import unittest
from pathlib import Path

from evaluate_v9e5 import cases, suite, load_bundle, INTENTS
from test_evaluate_v9e5 import synthetic_bundle
from prepare_unified_v9b1 import skeleton
from v9f2 import disjoint, metrics


class HoldoutTest(unittest.TestCase):
    def setUp(self):
        self.rows = cases(suite(v9f2=True)[0].decode(), v9f2=True)

    def test_inventory(self):
        self.assertEqual(set(INTENTS), {r['intent'] for r in self.rows})
        self.assertEqual(len(set(map(skeleton, self.rows))), 64)
        self.assertEqual(Counter(r['expected'] for r in self.rows),
                         dict(PREVIEW=36, NO_ACTION=8, CLARIFY=28))
        self.assertEqual(sum(r['group']=='state' for r in self.rows), 8)

    def test_leakage(self):
        row = self.rows[0]
        with self.assertRaisesRegex(ValueError, 'text overlap'):
            disjoint([row], [dict(row,text=row['text'].upper())], 'sample')
        with self.assertRaisesRegex(ValueError, 'pattern overlap'):
            disjoint([row], [dict(row,text=row['text'].replace('Marostica','Bardolino'))], 'sample')

    def test_wrong_state(self):
        raw = suite(v9f2=True)[0].decode().replace('state|route|CLARIFY|1|0|Treviso|Vicenza|',
                                                   'state|route|CLARIFY|0|0|||')
        with self.assertRaisesRegex(ValueError, 'Invalid state pair'):
            cases(raw, v9f2=True)

    def test_joint_metric(self):
        details = [dict(r, gold=r, guard=dict(disposition=r['expected'],known_preview_agreement=True))
                   for r in self.rows]
        self.assertEqual(metrics(details)['both_states_correct'], 8)
        pair = next(d for d in details if d['group']=='state')
        positive = next(d for d in details if d['text']==pair['text'])
        positive['guard']['known_preview_agreement']=False
        self.assertEqual(metrics(details)['both_states_correct'], 7)
        pair['guard']['disposition']='PREVIEW'
        self.assertEqual(metrics(details)['both_states_correct'], 7)
        self.assertEqual(metrics(details)['semantic_correct'], 70)

    def test_bundle_isolation(self):
        with tempfile.TemporaryDirectory() as tmp:
            path=Path(tmp)/'synthetic.zip'
            synthetic_bundle(path,v9f2=True)
            with self.assertRaisesRegex(ValueError,'Not a real emission export'):
                load_bundle(path,v9f2=True)
            with self.assertRaisesRegex(ValueError,'provenance'):
                load_bundle(path,allow_synthetic=True)
            data,_=load_bundle(path,allow_synthetic=True,v9f2=True)
            self.assertEqual(data['unique_inferences'],64)


if __name__ == '__main__':
    unittest.main()
