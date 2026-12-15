import re
import unittest
from types import SimpleNamespace

import torch
from torch import nn

from motonlu_v9 import UnifiedNLU, encode, collate, losses, INTENTS, BIO, PREFERENCES, IGNORE


def tokenizer(text, **kwargs):
    offsets = [(0,0)] + [m.span() for m in re.finditer(r'\S+', text)] + [(0,0)]
    return dict(input_ids=list(range(1,len(offsets)+1)), attention_mask=[1]*len(offsets), offset_mapping=offsets)


def row(text='Vai a Alba', intent='NEW_ROUTE', entity='Alba', positive=None, known=(), supervised=True):
    entities=[] if entity is None else [dict(role='DESTINATION',start=text.index(entity),end=text.index(entity)+len(entity),text=entity)]
    return dict(id='test',text=text,intent=intent,entities=entities,preferences=positive,
                preference_known=list(known),entity_supervised=supervised)


class FakeEncoder(nn.Module):
    def __init__(self):
        super().__init__()
        self.config=SimpleNamespace(hidden_size=8)
        self.embedding=nn.Embedding(64,8)
        self.linear=nn.Linear(8,8)

    def forward(self,input_ids,attention_mask,return_dict):
        return SimpleNamespace(last_hidden_state=self.linear(self.embedding(input_ids)))


class V9Tests(unittest.TestCase):
    def test_bio_and_padding(self):
        r=encode(row('Vai a San Leo',entity='San Leo'),tokenizer)
        self.assertEqual(r['entities'],[IGNORE,0,0,BIO.index('B-DESTINATION'),BIO.index('I-DESTINATION'),IGNORE])
        s=encode(row('No',intent='NO_ACTION',entity=None,supervised=False),tokenizer)
        b=collate([r,s],0)
        self.assertEqual(b['entities'][1].tolist(),[IGNORE]*6)
        self.assertEqual(b['attention_mask'][1].tolist(),[1,1,1,0,0,0])

    def test_partial_preferences(self):
        r=encode(row(positive=['ASPHALT_ONLY'],known=['ASPHALT_ONLY','AVOID_HIGHWAYS']),tokenizer)
        self.assertEqual(sum(r['preference_mask']),2)
        self.assertEqual(sum(r['preferences']),1)
        self.assertTrue(r['preference_mask'][PREFERENCES.index('AVOID_HIGHWAYS')])
        self.assertFalse(r['preference_mask'][PREFERENCES.index('POI_CAFE')])

    def test_invalid_supervision(self):
        with self.assertRaises(ValueError): encode(row(positive=['ASPHALT_ONLY']),tokenizer)
        with self.assertRaises(ValueError): encode(row(supervised=False),tokenizer)
        with self.assertRaises(ValueError): encode(row(),tokenizer,max_length=2)
        with self.assertRaises(ValueError): encode(row('Vai ad Alba',entity='lba'),tokenizer)

    def test_masked_gradients(self):
        a=encode(row(positive=['ASPHALT_ONLY'],known=['ASPHALT_ONLY','AVOID_HIGHWAYS']),tokenizer)
        b=encode(row('No',intent='NO_ACTION',entity=None,supervised=False),tokenizer)
        batch=collate([a,b],0)
        outputs=[torch.randn(2,len(INTENTS),requires_grad=True),torch.randn(2,5,len(BIO),requires_grad=True),torch.randn(2,len(PREFERENCES),requires_grad=True)]
        total,parts=losses(outputs,batch)
        self.assertTrue(torch.isfinite(total))
        total.backward()
        self.assertEqual(outputs[1].grad[batch['entities']==IGNORE].abs().sum().item(),0)
        self.assertEqual(outputs[2].grad[~batch['preference_mask']].abs().sum().item(),0)
        self.assertGreater(outputs[2].grad[batch['preference_mask']].abs().sum().item(),0)
        self.assertGreater(outputs[1].grad[batch['entities']!=IGNORE].abs().sum().item(),0)

    def test_empty_masks(self):
        b=collate([encode(row('No',intent='NO_ACTION',entity=None,supervised=False),tokenizer)],0)
        m=UnifiedNLU(FakeEncoder())
        total,parts=losses(m(b['input_ids'],b['attention_mask']),b)
        self.assertEqual(parts['entity'].item(),0)
        self.assertEqual(parts['preference'].item(),0)
        self.assertTrue(torch.isfinite(total))
        total.backward()
        self.assertEqual(m.entity_head.weight.grad.abs().sum().item(),0)
        self.assertEqual(m.preference_head.weight.grad.abs().sum().item(),0)
        self.assertGreater(m.intent_head.weight.grad.abs().sum().item(),0)

    def test_same_initial_heads_and_encoder_gradient(self):
        a=UnifiedNLU(FakeEncoder())
        torch.rand(100)
        b=UnifiedNLU(FakeEncoder())
        for name in ('intent_head','entity_head','preference_head'):
            self.assertTrue(torch.equal(getattr(a,name).weight,getattr(b,name).weight))
            self.assertTrue(torch.equal(getattr(a,name).bias,getattr(b,name).bias))
        batch=collate([encode(row(positive=['ASPHALT_ONLY'],known=['ASPHALT_ONLY']),tokenizer)],0)
        outputs=a(batch['input_ids'],batch['attention_mask'])
        self.assertEqual([tuple(o.shape) for o in outputs],[(1,15),(1,5,29),(1,30)])
        losses(outputs,batch)[0].backward()
        self.assertTrue(all(p.grad is not None and torch.isfinite(p.grad).all() for p in a.parameters()))
        self.assertGreater(a.encoder.embedding.weight.grad.abs().sum().item(),0)


if __name__=='__main__':
    torch.set_num_threads(1)
    unittest.main()
