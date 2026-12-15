import unittest
import copy
import torch
from torch import nn
from v9_training import groups, order_for_epoch, backward_group, make_optimizer, make_scheduler, update, parameter_hash, cosine_factor


class Toy(nn.Module):
    def __init__(self):
        super().__init__()
        self.encoder=nn.Embedding(10,4)
        self.intent=nn.Linear(4,3)
        self.entity=nn.Linear(4,2)
        self.preference=nn.Linear(4,2)

    def forward(self,ids,mask):
        h=self.encoder(ids)
        return self.intent(h[:,0]),self.entity(h),self.preference(h[:,0])


def batch(ids, targets, entities, known):
    return dict(input_ids=torch.tensor(ids),attention_mask=torch.ones_like(torch.tensor(ids)),
                intent=torch.tensor(targets),entities=torch.tensor(entities),
                preferences=torch.zeros(len(ids),2),preference_mask=torch.tensor(known,dtype=torch.bool))


class TrainingTests(unittest.TestCase):
    def test_group_order_tail(self):
        a=order_for_epoch(19,47,1)
        self.assertEqual(a,order_for_epoch(19,47,1))
        self.assertNotEqual(a,order_for_epoch(19,47,2))
        g=list(groups(a,8,2))
        self.assertEqual([list(map(len,x)) for x in g],[[8,8],[3]])
        self.assertEqual([i for x in g for y in x for i in y],a)

    def test_accumulation_matches_full_batch(self):
        a=batch([[1,2],[3,4]],[0,1],[[1,0],[0,1]],[[1,1],[0,1]])
        b=batch([[5,6]],[2],[[-100,-100]],[[0,0]])
        full={k:torch.cat([a[k],b[k]]) for k in a}
        m=Toy(); n=copy.deepcopy(m)
        l,den=backward_group(m,[a,b]); ref,_=backward_group(n,[full])
        self.assertEqual(den,(3,4,3))
        torch.testing.assert_close(torch.tensor(l),torch.tensor(ref))
        for p,q in zip(m.parameters(),n.parameters()): torch.testing.assert_close(p.grad,q.grad)

    def test_all_masked(self):
        b=batch([[5,6]],[2],[[-100,-100]],[[0,0]])
        m=Toy(); l,den=backward_group(m,[b])
        self.assertEqual(den,(1,0,0)); self.assertEqual(l[1:],[0.,0.])
        self.assertEqual(m.entity.weight.grad.abs().sum().item(),0.)
        self.assertEqual(m.preference.weight.grad.abs().sum().item(),0.)

    def test_scheduler_and_update(self):
        m=Toy(); o=make_optimizer(m); s=make_scheduler(o,1,4)
        b=batch([[1,2]],[0],[[1,0]],[[1,1]])
        initial=parameter_hash(m)
        report=[update(m,o,s,[b]) for _ in range(4)]
        self.assertEqual(report[0]['used_lr'],[0.,0.])
        self.assertEqual(report[1]['used_lr'],[2e-5,1e-4])
        self.assertEqual(report[-1]['next_lr'],[0.,0.])
        self.assertNotEqual(initial,parameter_hash(m))
        self.assertAlmostEqual(cosine_factor(2,1,3),.5)

    def test_frozen_parameter_rejected(self):
        m=Toy(); m.encoder.weight.requires_grad=False
        with self.assertRaises(ValueError): make_optimizer(m)


if __name__=='__main__':
    torch.set_num_threads(1)
    unittest.main()
