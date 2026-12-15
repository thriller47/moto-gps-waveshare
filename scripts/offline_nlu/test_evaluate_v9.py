import unittest
from evaluate_v9 import decode_bio, metrics

INTENTS=['NEW_ROUTE','STOP_FUEL','NO_ACTION','REJECT']


def gold(i='NEW_ROUTE', ident='x', supervised=True, known=(), positive=(), entities=()):
    return dict(id=ident,text='Vai a Alba',intent=i,entity_supervised=supervised,
                preference_known=list(known),preferences=list(positive),entities=list(entities))


def pred(i='NEW_ROUTE', ident='x', preferences=(), entities=(), issues=()):
    return dict(id=ident,intent=i,preferences=list(preferences),entities=list(entities),bio_issues=list(issues))


class EvalTests(unittest.TestCase):
    def test_bio_multiword(self):
        s, issues=decode_bio('San Leo',[(0,0),(0,3),(4,7),(0,0)],['O','B-WAYPOINT','I-WAYPOINT','O'])
        self.assertEqual(s,[dict(role='WAYPOINT',start=0,end=7,text='San Leo')])
        self.assertEqual(issues,[])

    def test_orphan_i_is_flagged(self):
        s, issues=decode_bio('Alba',[(0,4)],['I-DESTINATION'])
        self.assertEqual(len(s),1)
        self.assertTrue(issues)

    def test_unknown_preferences_ignored(self):
        m=metrics([gold(known=['A'],positive=['A'])],[pred(preferences=['A','B'])],INTENTS)
        self.assertEqual(m['known_full_exact'],1)
        self.assertEqual(m['preference_micro_f1'],1)

    def test_known_negative_matters(self):
        m=metrics([gold(known=['A','B'],positive=['A'])],[pred(preferences=['A','B'])],INTENTS)
        self.assertEqual(m['known_full_exact'],0)
        self.assertEqual(m['preference_counts']['fp'],1)

    def test_masked_spans_not_scored_but_reported(self):
        m=metrics([gold('NO_ACTION',supervised=False)],[pred('NO_ACTION',entities=[dict(role='DESTINATION',start=6,end=10)])],INTENTS)
        self.assertEqual(m['known_full_exact'],1)
        self.assertEqual(m['counters']['raw_spans_on_non_executable'],1)
        self.assertIsNone(m['span_f1'])

    def test_false_actions_and_macro(self):
        rows=[gold(ident='a'),gold(ident='b'),gold('REJECT','c',False)]
        ps=[pred(ident='a'),pred(ident='b'),pred(ident='c')]
        m=metrics(rows,ps,INTENTS)
        self.assertEqual(m['counters']['false_executable_intent'],1)
        self.assertAlmostEqual(m['intent_accuracy'],2/3)
        self.assertAlmostEqual(m['intent_macro_f1'],.4)

    def test_wrong_role_or_bio_issue(self):
        entity=dict(role='DESTINATION',start=6,end=10)
        m=metrics([gold(entities=[entity])],[pred(entities=[entity],issues=['orphan'])],INTENTS)
        self.assertEqual(m['span_f1'],1)
        self.assertEqual(m['known_full_exact'],0)

    def test_id_mismatch(self):
        with self.assertRaises(ValueError): metrics([gold()],[pred(ident='wrong')],INTENTS)


if __name__=='__main__': unittest.main()
