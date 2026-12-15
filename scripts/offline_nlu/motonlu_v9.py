#!/usr/bin/env python3
"""V9c shared encoder, role BIO and masked multitask losses (no trainer)."""
import torch
from torch import nn
from torch.nn import functional as F

from build_unified_v9 import INTENTS, ROLES, PREFERENCES, spans, require

BIO = ['O'] + [p+r for r in ROLES for p in ('B-', 'I-')]
IGNORE = -100


class UnifiedNLU(nn.Module):
    def __init__(self, encoder, head_seed=4901):
        super().__init__()
        self.encoder = encoder
        self.dropout = nn.Dropout(.1)
        width = encoder.config.hidden_size
        # Same initial heads even if encoder initialization consumed different RNG.
        with torch.random.fork_rng(devices=[]):
            torch.manual_seed(head_seed)
            self.intent_head = nn.Linear(width, len(INTENTS))
            self.entity_head = nn.Linear(width, len(BIO))
            self.preference_head = nn.Linear(width, len(PREFERENCES))

    def forward(self, input_ids, attention_mask):
        hidden = self.encoder(input_ids=input_ids, attention_mask=attention_mask,
                              return_dict=True).last_hidden_state
        pooled = self.dropout(hidden[:, 0])
        return self.intent_head(pooled), self.entity_head(self.dropout(hidden)), self.preference_head(pooled)


def encode(row, tokenizer, max_length=128):
    text = row['text']
    spans(text, row['entities'])
    enc = tokenizer(text, truncation=False, padding=False, return_offsets_mapping=True,
                    return_attention_mask=True)
    offsets = [tuple(x) for x in enc['offset_mapping']]
    ids, mask = enc['input_ids'], enc['attention_mask']
    require(0 < len(ids) == len(mask) == len(offsets) <= max_length and all(mask),
            'Invalid/overlong tokenization: '+row['id'])
    require(all(0 <= a <= b <= len(text) for a,b in offsets), 'Invalid token offsets: '+row['id'])
    supervise = row['entity_supervised']
    labels = [0 if supervise and a < b else IGNORE for a,b in offsets]
    require(supervise or not row['entities'], 'Masked entity row has spans')
    for e in row['entities']:
        start, end = e['start'], e['end']
        ix = [i for i,(a,b) in enumerate(offsets) if a < b and a < end and b > start]
        require(bool(ix), 'Missing entity tokens: '+row['id'])
        require(all(start <= offsets[i][0] < offsets[i][1] <= end for i in ix),
                'Token crosses entity boundary: '+row['id'])
        require(offsets[ix[0]][0] == start and offsets[ix[-1]][1] == end,
                'Unrepresentable entity boundaries: '+row['id'])
        for j,i in enumerate(ix):
            require(labels[i] == 0, 'Overlapping entity labels: '+row['id'])
            labels[i] = BIO.index(('B-' if j == 0 else 'I-')+e['role'])
    known = set(row['preference_known'])
    positive = set(row['preferences'] or [])
    require(positive <= known <= set(PREFERENCES), 'Invalid preference mask: '+row['id'])
    require(row['intent'] in INTENTS, 'Unknown intent: '+row['id'])
    return dict(input_ids=ids, attention_mask=mask, offsets=offsets, entities=labels,
                intent=INTENTS.index(row['intent']), preferences=[float(p in positive) for p in PREFERENCES],
                preference_mask=[p in known for p in PREFERENCES])


def collate(rows, pad_id):
    require(bool(rows) and pad_id is not None, 'Empty batch or missing pad token')
    n = max(len(r['input_ids']) for r in rows)
    def pad(field, value):
        return torch.tensor([r[field]+[value]*(n-len(r[field])) for r in rows], dtype=torch.long)
    return dict(input_ids=pad('input_ids',pad_id), attention_mask=pad('attention_mask',0),
                entities=pad('entities',IGNORE), intent=torch.tensor([r['intent'] for r in rows]),
                preferences=torch.tensor([r['preferences'] for r in rows], dtype=torch.float32),
                preference_mask=torch.tensor([r['preference_mask'] for r in rows], dtype=torch.bool))


def losses(outputs, batch):
    """Unweighted baseline: each head averages only its supervised entries."""
    intent, entity, preference = outputs
    i = F.cross_entropy(intent, batch['intent'])
    em = batch['entities'] != IGNORE
    pm = batch['preference_mask']
    # Empty selections yield a differentiable zero, not mean(empty) = NaN.
    e = F.cross_entropy(entity[em], batch['entities'][em]) if em.any() else entity[em].sum()
    p = F.binary_cross_entropy_with_logits(preference[pm], batch['preferences'][pm]) if pm.any() else preference[pm].sum()
    return i+e+p, dict(intent=i, entity=e, preference=p)
