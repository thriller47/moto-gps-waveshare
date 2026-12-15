import unittest
from prepare_unified_v9b1 import ROOT, annotated, cases, audit


class PilotTests(unittest.TestCase):
    def test_authored_suite(self):
        rows = cases((ROOT/'v9b1_cases.txt').read_text(encoding='utf-8'))
        self.assertEqual(len(rows),120)
        self.assertEqual(sum(r['split']=='train' for r in rows),30)

    def test_partial_preferences(self):
        r = annotated('validation','NEW_ROUTE','Vai a [DESTINATION:Alba] senza evitare autostrade#!AVOID_HIGHWAYS','x')
        self.assertEqual(r['preferences'],[])
        self.assertEqual(r['preference_known'],['AVOID_HIGHWAYS'])
        self.assertEqual(r['entities'][0],dict(role='DESTINATION',start=6,end=10,text='Alba'))

    def test_context_and_nearby(self):
        r = annotated('validation','NEARBY_SERVICE','Cerco un bar qui vicino#POI_BAR','x')
        self.assertEqual(len(r['preference_known']),5)
        self.assertFalse(r['requires_active'])
        r = annotated('validation','STOP_COFFEE','Sosta caffè tra [STOP_TIME:10 minuti]','y')
        self.assertTrue(r['requires_active'])
        self.assertIsNone(r['preferences'])

    def test_invalid_slots(self):
        with self.assertRaises(ValueError):
            annotated('validation','ADD_PLACE','Metti [DESTINATION:Alba]','x')

    def test_exact_legacy_collision(self):
        r = annotated('validation','NEW_ROUTE','Vai a [DESTINATION:Alba]','x')
        with self.assertRaisesRegex(ValueError,'exact collisions'):
            audit([], [dict(row=dict(text='VAI A ALBA!'))], [], [r])

    def test_template_collision(self):
        a = annotated('train','NEW_ROUTE','Vai a [DESTINATION:Alba]','a')
        b = annotated('validation','NEW_ROUTE','Vai a [DESTINATION:Bra]','b')
        with self.assertRaisesRegex(ValueError,'template collisions'):
            audit([a], [], [], [b])


if __name__=='__main__': unittest.main()
