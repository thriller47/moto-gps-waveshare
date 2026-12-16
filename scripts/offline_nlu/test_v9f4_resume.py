"""Actual CPU dropout/optimizer resume test, needs PyTorch."""
import copy
import unittest

import torch
from torch import nn
from train_motonlu_v9 import run_window
from v9_training import make_optimizer, make_scheduler


class Toy(nn.Module):
    def __init__(self):
        super().__init__()
        self.encoder=nn.Embedding(64,8)
        self.dropout=nn.Dropout(.3)
        self.intent=nn.Linear(8,3)
        self.entity=nn.Linear(8,2)
        self.preference=nn.Linear(8,2)

    def forward(self,ids,mask):
        h=self.dropout(self.encoder(ids))
        return self.intent(h[:,0]),self.entity(h),self.preference(h[:,0])


class ResumeTest(unittest.TestCase):
    def test_resume_mid_pass(self):
        torch.set_num_threads(1)
        torch.manual_seed(47)
        model=Toy()
        fork=copy.deepcopy(model)
        rows=[dict(input_ids=[j+1,2],attention_mask=[1,1],intent=j%3,
                   entities=[0,1],preferences=[1.,0.],preference_mask=[True,True]) for j in range(32)]
        def setup(m):
            o=make_optimizer(m); return o,make_scheduler(o,1,7)
        o,s=setup(model)
        run_window(model,o,s,rows,0,0,7)
        o2,s2=setup(fork)
        run_window(fork,o2,s2,rows,0,0,3)
        state=copy.deepcopy((fork.state_dict(),o2.state_dict(),s2.state_dict(),torch.get_rng_state()))
        resumed=Toy()
        o3,s3=setup(resumed)
        resumed.load_state_dict(state[0]);o3.load_state_dict(state[1]);s3.load_state_dict(state[2])
        torch.set_rng_state(state[3])
        run_window(resumed,o3,s3,rows,0,3,7)
        self.assertEqual(s.last_epoch,s3.last_epoch)
        self.assertEqual(s3.get_last_lr(),[0.,0.])
        for a,b in zip(model.parameters(),resumed.parameters()):
            torch.testing.assert_close(a,b,rtol=0,atol=0)


if __name__=='__main__':
    unittest.main()
