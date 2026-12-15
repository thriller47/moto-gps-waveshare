import unittest
from evaluate_v9d3 import legacy_groups, paired


def item(ident='x',source='v72',negative=False,split='validation'):
    row=dict(id=ident,text='test',split=split)
    if source=='v72': row['tags']=['NO_ACTION' if negative else 'POINT_TO_POINT']
    else: row['action']='REJECT' if negative else 'STOP_COFFEE'
    return dict(row=row,source=source,suite=source+'/dataset.jsonl')


def convert(row,source):
    return dict(id=row['id'],text=row['text'],intent='NEW_ROUTE'),None


class Tests(unittest.TestCase):
    def test_projection_and_negative_separation(self):
        rows=[item(),item('y',negative=True),item('z',source='v8e',negative=True)]
        p,n=legacy_groups(rows,convert)
        self.assertEqual(len(p['v72/dataset.jsonl:validation']),1)
        self.assertEqual(sum(map(len,n.values())),2)
        self.assertFalse(n['v8e/dataset.jsonl:validation'][0]['entity_supervised'])

    def test_duplicate_and_train_rejected(self):
        with self.assertRaises(ValueError): legacy_groups([item(),item()],convert)
        with self.assertRaises(ValueError): legacy_groups([item(split='train')],convert)

    def test_projection_failure(self):
        with self.assertRaises(ValueError): legacy_groups([item()],lambda r,s:(None,'deferred'))

    def test_paired(self):
        a=dict(count=5,errors=[dict(id='x'),dict(id='y')])
        b=dict(count=5,errors=[dict(id='y'),dict(id='z'),dict(id='w')])
        self.assertEqual(paired(a,b),dict(both_correct=1,both_wrong=1,only_a_correct=2,only_b_correct=1))


if __name__=='__main__': unittest.main()
