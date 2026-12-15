import unittest
from prepare_v9d1 import ROOT, cases, audit
from prepare_unified_v9b1 import annotated


class ValidationTests(unittest.TestCase):
    def test_authored_balance(self):
        rows=cases((ROOT/'v9d1_validation.txt').read_text(encoding='utf-8'))
        self.assertEqual(len(rows),150)
        self.assertEqual(len({r['intent'] for r in rows}),15)
        self.assertTrue(all(r['split']=='validation' for r in rows))

    def test_legacy_collision(self):
        r=annotated('validation','NEW_ROUTE','Vai a [DESTINATION:Alba]','test')
        with self.assertRaisesRegex(ValueError,'exact'):
            audit([],[],[],[dict(row=dict(text='VAI A ALBA!'))],[],[r])

    def test_challenge_template_collision(self):
        a=annotated('challenge','NEW_ROUTE','Vai a [DESTINATION:Bra]','a')
        b=annotated('validation','NEW_ROUTE','Vai a [DESTINATION:Alba]','b')
        with self.assertRaisesRegex(ValueError,'skeleton'):
            audit([],[],[a],[],[],[b])

    def test_train_unchanged(self):
        a=annotated('train','NEW_ROUTE','Vai a [DESTINATION:Bra]','a')
        b=annotated('validation','NO_ACTION','Non modificare nulla','b')
        train=[a]
        self.assertEqual(audit(train,[],[],[],[],[b]),[b])
        self.assertEqual(train,[a])


if __name__=='__main__': unittest.main()
