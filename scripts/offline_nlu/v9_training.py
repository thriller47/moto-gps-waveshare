"""V9 optimizer primitives; CPU FP32, count-normalized gradient accumulation."""
import math
import hashlib
import random

import torch
from torch.nn import functional as F


def order_for_epoch(size, seed, epoch):
    order = list(range(size))
    random.Random(seed + epoch).shuffle(order)
    return order


def groups(order, batch=8, accumulation=2):
    if batch < 1 or accumulation < 1:
        raise ValueError('Invalid batch or accumulation')
    size = batch * accumulation
    for start in range(0, len(order), size):
        chunk = order[start:start+size]
        yield [chunk[i:i+batch] for i in range(0, len(chunk), batch)]


def counts(batch):
    return (batch['intent'].numel(), int((batch['entities'] != -100).sum()),
            int(batch['preference_mask'].sum()))


def summed_losses(outputs, batch):
    i, e, p = outputs
    em = batch['entities'] != -100
    pm = batch['preference_mask']
    return (F.cross_entropy(i, batch['intent'], reduction='sum'),
            F.cross_entropy(e[em], batch['entities'][em], reduction='sum') if em.any() else e[em].sum(),
            F.binary_cross_entropy_with_logits(p[pm], batch['preferences'][pm], reduction='sum') if pm.any() else p[pm].sum())


def backward_group(model, batches):
    den = tuple(sum(c) for c in zip(*(counts(b) for b in batches)))
    if not den or not den[0]:
        raise ValueError('Empty optimizer group')
    totals = [0., 0., 0.]
    for batch in batches:
        sums = summed_losses(model(batch['input_ids'], batch['attention_mask']), batch)
        terms = [v/max(1,n) for v,n in zip(sums,den)]
        loss = sum(terms)
        if not torch.isfinite(loss).item():
            raise FloatingPointError('Nonfinite training loss')
        loss.backward()
        for j,t in enumerate(terms):
            totals[j] += float(t.detach())
    return totals, den


def make_optimizer(model, encoder_lr=2e-5, head_lr=1e-4):
    params = {'encoder': [], 'heads': []}
    for name,p in model.named_parameters():
        if not p.requires_grad:
            raise ValueError('Unexpected frozen parameter: '+name)
        params['encoder' if name.startswith('encoder.') else 'heads'].append(p)
    if not all(params.values()):
        raise ValueError('Missing optimizer parameter group')
    return torch.optim.AdamW([dict(params=params['encoder'],lr=encoder_lr),
                              dict(params=params['heads'],lr=head_lr)], weight_decay=.01)


def cosine_factor(step, warmup, total):
    if not 0 <= warmup < total:
        raise ValueError('Invalid scheduler horizon')
    if step < warmup:
        return step/max(1,warmup)
    progress = min(1., (step-warmup)/(total-warmup))
    return .5*(1+math.cos(math.pi*progress))


def make_scheduler(optimizer, warmup, total):
    return torch.optim.lr_scheduler.LambdaLR(optimizer, lambda step: cosine_factor(step,warmup,total))


def update(model, optimizer, scheduler, batches):
    model.train()
    optimizer.zero_grad(set_to_none=True)
    used_lr = [g['lr'] for g in optimizer.param_groups]
    loss, den = backward_group(model,batches)
    norm = torch.nn.utils.clip_grad_norm_(model.parameters(),1.,error_if_nonfinite=True)
    optimizer.step()
    scheduler.step()
    return dict(losses=loss, supervised=den, grad_norm=float(norm), used_lr=used_lr,
                next_lr=scheduler.get_last_lr())


def parameter_hash(model):
    h=hashlib.sha256()
    for name,p in model.named_parameters():
        h.update(name.encode())
        h.update(p.detach().cpu().contiguous().numpy().tobytes())
    return h.hexdigest()
