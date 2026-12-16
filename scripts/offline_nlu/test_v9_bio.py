import itertools
import random
import unittest
from v9_bio import viterbi

L = ['O','B-X','I-X','B-Y','I-Y']


class BioTests(unittest.TestCase):
    def test_global_not_greedy(self):
        self.assertEqual(viterbi([[4,3,0,0,0],[0,0,10,0,0]],[(0,1),(2,3)],L),['B-X','I-X'])

    def test_legal_path_unchanged(self):
        self.assertEqual(viterbi([[0,9,0,0,0],[0,0,9,0,0]],[(0,1),(2,3)],L),['B-X','I-X'])

    def test_special_breaks_span(self):
        self.assertEqual(viterbi([[0,9,0,0,0],[0,0,99,0,0],[5,1,99,0,0]],[(0,1),(0,0),(2,3)],L),['B-X','O','O'])

    def test_wrong_role_and_overlap(self):
        self.assertEqual(viterbi([[0,9,0,0,0],[3,0,1,2,10]],[(0,1),(2,3)],L),['B-X','O'])
        self.assertEqual(viterbi([[0,9,0,0,0],[3,0,10,0,0]],[(0,2),(1,3)],L),['B-X','O'])

    def test_brute_force_optimality(self):
        rng=random.Random(47)
        for _ in range(50):
            rows=[[rng.randint(-5,5) for _ in L] for _ in range(4)]
            path=viterbi(rows,[(i,i+1) for i in range(4)],L)
            def valid(p):
                return all(not x.startswith('I-') or i>0 and p[i-1] in ('B-'+x[2:],x) for i,x in enumerate(p))
            def score(p): return sum(r[L.index(x)] for r,x in zip(rows,p))
            self.assertTrue(valid(path))
            self.assertEqual(score(path),max(score(p) for p in itertools.product(L,repeat=4) if valid(p)))

    def test_bad_inputs(self):
        with self.assertRaises(ValueError): viterbi([[0,float('nan'),0,0,0]],[(0,1)],L)
        with self.assertRaises(ValueError): viterbi([[0]],[(0,1)],L)
        with self.assertRaises(ValueError): viterbi([[0,1]],[(0,1)],['O','I-X'])


if __name__=='__main__': unittest.main()
