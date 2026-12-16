import unittest
from collections import Counter
from prepare_v9f3 import allocate, mandatory, select, coverage
from build_unified_v9 import jsonl


def example(i):
    text=f'visita posto{i}'
    return dict(id=f'v72:v7-train-{i}',text=text,source='v72',
                source_family='address' if i%4==0 else 'route',
                intent='NEW_ROUTE',entities=[dict(role='DESTINATION',text=f'posto{i}',start=7,end=len(text))],
                entity_supervised=True,preferences=['ASPHALT_ONLY'] if i%2 else [],
                preference_known=['ASPHALT_ONLY'],review_category=None)


class ReductionTest(unittest.TestCase):
    def test_quota(self):
        for size in (6,8,10):
            result=allocate({'a':8,'b':2},{'a':1,'b':2},size)
            self.assertEqual(sum(result.values()),size)
            self.assertEqual(result['b'],2)
        with self.assertRaises(ValueError):
            allocate({'a':8,'b':2},{'a':1,'b':2},2)

    def test_selection(self):
        rows=[example(i) for i in range(600)]
        rows[0]['source_family']='v8d/train/contrast/0/0'
        rows[0]['preferences']=['MIDPOINT']
        rows[0]['preference_known']=['MIDPOINT']
        rows[1]['id']='v72:v71-train-1'
        rows[2]['id']='authored'
        rows[2]['source']='v9b1-authored'
        formats={r['id']:('natural' if i%5<2 else 'stt') for i,r in enumerate(rows) if r['source']=='v72'}
        before=jsonl(rows)
        result,_=select(rows,(300,400),formats)
        again,_=select(rows,(300,400),formats)
        ids=[{r['id'] for r in result[size][0]} for size in (300,400)]
        self.assertEqual(list(map(len,ids)),[300,400])
        self.assertTrue(ids[0]<ids[1])
        self.assertTrue(mandatory(rows)<=ids[0])
        self.assertEqual(coverage(rows)['families'],result[300][1]['families'])
        for size in (300,400):
            self.assertEqual(result[size],again[size])
            mix=result[size][1]['v72_format']
            self.assertLess(abs(mix['natural']/sum(mix.values())-.4),.01)
        self.assertEqual(before,jsonl(rows))

    def test_duplicate(self):
        row=example(1)
        with self.assertRaisesRegex(ValueError,'Duplicate IDs'):
            select([row,row],(1,))
        with self.assertRaisesRegex(ValueError,'Duplicate text'):
            select([row,dict(row,id='other')],(1,))

    def test_mask_and_rare(self):
        rows=[example(i) for i in range(600)]
        rows[0]['preference_known']=[]
        rows[1]['preferences']=[]
        rows[1]['preference_known']=['AVOID_HIGHWAYS']
        result,_=select(rows,(300,))
        selected,stats=result[300]
        self.assertTrue({'v72:v7-train-0','v72:v7-train-1'}<={r['id'] for r in selected})
        self.assertEqual(stats['negative']['AVOID_HIGHWAYS'],1)


if __name__=='__main__':
    unittest.main()
