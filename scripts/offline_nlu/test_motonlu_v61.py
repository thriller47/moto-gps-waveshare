"""CPU smoke tests for the V6.1 optimizer mechanics (no pretrained download)."""
import unittest
import torch
from torch import nn
from transformers import get_cosine_schedule_with_warmup
from motonlu_v61 import accumulation_groups,group_denominators

class TrainingMechanics(unittest.TestCase):
    def test_tail_group(self):
        self.assertEqual(list(accumulation_groups(range(5),2)),[[0,1],[2,3],[4]])

    def test_weighted_denominators(self):
        a=dict(token_labels=torch.tensor([[0,1,-100]]),role_labels=torch.tensor([[0,-100,-100]]),tag_labels=torch.zeros(1,3))
        b=dict(token_labels=torch.tensor([[1,-100,-100],[0,0,1]]),role_labels=torch.tensor([[1,-100,-100],[1,-100,-100]]),tag_labels=torch.zeros(2,3))
        self.assertEqual(group_denominators([a,b],torch.tensor([1.,2.]),torch.tensor([2.,3.])),(9.,9,8.))

    def test_accumulation_matches_weighted_batch_gradient(self):
        labels=torch.tensor([0,1,1])
        features=torch.tensor([[1.,2.],[3.,4.],[5.,6.]])
        weight=torch.tensor([1.,3.])
        model=nn.Linear(2,2,bias=False)
        loss=nn.CrossEntropyLoss(weight=weight,reduction="sum")
        denom=weight[labels].sum()
        (loss(model(features),labels)/denom).backward()
        expected=model.weight.grad.clone()
        model.zero_grad()
        for sl in (slice(0,2),slice(2,3)):
            (loss(model(features[sl]),labels[sl])/denom).backward()
        torch.testing.assert_close(model.weight.grad,expected)

    def test_scheduler_resume(self):
        def new():
            p=nn.Parameter(torch.ones(1))
            opt=torch.optim.AdamW([{"params":[p],"lr":2e-5}])
            return opt,get_cosine_schedule_with_warmup(opt,2,10)
        opt,sched=new()
        self.assertAlmostEqual(sched.get_last_lr()[0],0.)
        for _ in range(2):
            opt.step(); sched.step()
        self.assertAlmostEqual(sched.get_last_lr()[0],2e-5)
        for _ in range(3):
            opt.step(); sched.step()
        opt2,sched2=new()
        opt2.load_state_dict(opt.state_dict())
        sched2.load_state_dict(sched.state_dict())
        for _ in range(5):
            opt.step(); sched.step()
            opt2.step(); sched2.step()
            self.assertEqual(sched.get_last_lr(),sched2.get_last_lr())
        self.assertAlmostEqual(sched.get_last_lr()[0],0.)

if __name__=="__main__":
    unittest.main()
