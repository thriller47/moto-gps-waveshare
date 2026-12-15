#!/usr/bin/env python3
"""Read-only preflight for the V9 A/B experiment. No optimizer or checkpoints."""
import argparse
from collections import Counter
import gc
import hashlib
import json
from pathlib import Path

import torch
import transformers
from transformers import AutoConfig, AutoModel, AutoTokenizer
from build_unified_v9 import load, require
from v9_vocab import check_vocab
from motonlu_v9 import UnifiedNLU, encode, collate, losses, INTENTS, BIO, PREFERENCES

BASE = 'indigo-ai/BERTino'
REVISION = '90742427dedadb84c393de607c0d66785b59ef51'
V72_CHECKPOINT = '37cdd1b9d6d46f3cf67a28454f5cf05a8751d3747c665e7404d226ccaf920f73'
V72_DATASET = '22c29da04f3731f2c3d4f8ee3060bdd041aced836735833f681ab089909a2377'
FILES = {
    'train.jsonl': ('aa82cd4b324599f278593317f39aaf1f6514c5fcfd22f832993b950117bcb8d3',17729),
    'validation.jsonl': ('793b7c45b398f65692cd92b1ddf09bbc84dc2eb5fab4b3ab5211091de6aa1946',45),
}
HEAD_SEED = 4901


def file_hash(path):
    h = hashlib.sha256()
    with path.open('rb') as f:
        for chunk in iter(lambda: f.read(1024*1024), b''):
            h.update(chunk)
    return h.hexdigest()


def architecture(encoder, tokenizer, observed_ids):
    config = encoder.config
    shape = dict(model_type=config.model_type, layers=config.n_layers,
                 hidden=config.dim, attention_heads=config.n_heads,
                 ffn=config.hidden_dim, vocab=config.vocab_size,
                 max_positions=config.max_position_embeddings)
    require((shape['model_type'],shape['layers'],shape['hidden'],shape['attention_heads'],shape['ffn'])
            == ('distilbert',6,768,12,3072), 'Unexpected encoder architecture')
    shape.update(check_vocab(encoder, tokenizer, observed_ids=observed_ids))
    return shape


def head_hash(model):
    h = hashlib.sha256()
    for name,p in model.named_parameters():
        if not name.startswith('encoder.'):
            h.update(name.encode())
            h.update(p.detach().cpu().contiguous().numpy().tobytes())
    return h.hexdigest()


def smoke(encoder, batch, tokenizer, observed_ids):
    shape = architecture(encoder, tokenizer, observed_ids)
    model = UnifiedNLU(encoder, head_seed=HEAD_SEED)
    require(all(p.requires_grad for p in model.parameters()), 'Unexpected frozen parameters')
    model.train()
    torch.manual_seed(HEAD_SEED)
    before = head_hash(model)
    logits = model(batch['input_ids'],batch['attention_mask'])
    b,n = batch['input_ids'].shape
    require([tuple(x.shape) for x in logits]==[(b,len(INTENTS)),(b,n,len(BIO)),(b,len(PREFERENCES))],
            'Incorrect output shape')
    total,parts = losses(logits,batch)
    require(torch.isfinite(total).item(), 'Nonfinite loss')
    total.backward()
    bad = [name for name,p in model.named_parameters() if p.grad is None or not torch.isfinite(p.grad).all().item()]
    require(not bad, 'Missing/nonfinite gradients: '+str(bad))
    require(any(p.grad.abs().max().item()>0 for p in model.encoder.embeddings.parameters()),
            'No embedding gradient')
    require(any(p.grad.abs().max().item()>0 for p in model.encoder.transformer.layer[-1].parameters()),
            'No final-layer gradient')
    require(head_hash(model)==before, 'Head weights changed without optimizer')
    return dict(architecture=shape, parameters=sum(p.numel() for p in model.parameters()),
                head_sha256=before, shapes=[list(x.shape) for x in logits],
                losses={k:float(v.detach()) for k,v in parts.items()}, gradient_check=True)


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--pilot',type=Path,required=True)
    p.add_argument('--v72',type=Path,required=True)
    p.add_argument('--threads',type=int,default=4)
    p.add_argument('--allow-download',action='store_true',help='Allow download of pinned original checkpoint if not cached')
    a=p.parse_args()
    require(a.threads>=1,'Invalid thread count')
    torch.set_num_threads(a.threads)
    rows=[]
    for name,(h,n) in FILES.items():
        subset=load((a.pilot/name).read_bytes(),h)
        require(len(subset)==n,'Unexpected pilot split count')
        rows.extend(subset)
    meta=json.loads((a.v72/'metadata.json').read_text(encoding='utf-8'))
    require(meta.get('experiment')=='v7.2' and meta.get('base')==BASE and meta.get('revision')==REVISION
            and meta.get('dataset_sha256')==V72_DATASET,'V7.2 metadata mismatch')
    require(file_hash(a.v72/'best.pt')==V72_CHECKPOINT,'V7.2 checkpoint mismatch')
    opts=dict(revision=REVISION,local_files_only=not a.allow_download)
    original=AutoTokenizer.from_pretrained(BASE,use_fast=True,**opts)
    legacy=AutoTokenizer.from_pretrained(a.v72/'tokenizer',use_fast=True,local_files_only=True)
    require(original.is_fast and legacy.is_fast and original.get_vocab()==legacy.get_vocab()
            and original.all_special_ids==legacy.all_special_ids and original.pad_token_id==legacy.pad_token_id,
            'Tokenizer vocabulary/special ID mismatch')
    lengths=Counter()
    observed_ids=set()
    problems=[]
    errors=0
    examples={}
    for row in rows:
        try:
            enc=encode(row,original)
            require(enc==encode(row,legacy),'Tokenization differs between A/B: '+row['id'])
        except ValueError as exc:
            errors+=1
            if len(problems)<25: problems.append(dict(id=row['id'],error=str(exc),text=row['text']))
            continue
        lengths[len(enc['input_ids'])]+=1
        observed_ids.update(enc['input_ids'])
        if row.get('source')=='v72' and row['preference_known']: examples.setdefault('route',enc)
        if row['intent']=='STOP_COFFEE': examples.setdefault('context',enc)
        if row['intent']=='NO_ACTION': examples.setdefault('negative',enc)
        if 0<len(row['preference_known'])<len(PREFERENCES): examples.setdefault('partial',enc)
    report=dict(torch=torch.__version__,transformers=transformers.__version__,rows=len(rows),
                tokenized=sum(lengths.values()),max_tokens=max(lengths,default=0),
                tokenization_errors=errors,examples=problems,source_revision=REVISION,
                source_checkpoint_sha256=V72_CHECKPOINT,trained=False)
    if errors:
        print(json.dumps(report,ensure_ascii=False,indent=2))
        raise SystemExit('Preflight blocked: resolve tokenizer/annotation errors before training')
    require(len(examples)==4,'Missing mixed smoke batch')
    batch=collate(list(examples.values()),original.pad_token_id)
    encoder,info=AutoModel.from_pretrained(BASE,attn_implementation='eager',output_loading_info=True,**opts)
    require(not info.get('missing_keys') and not info.get('mismatched_keys') and not info.get('error_msgs'),
            'Original encoder weights not fully loaded: '+str(info))
    report['A_original']=smoke(encoder,batch,original,observed_ids)
    report['A_original']['unused_checkpoint_keys']=info.get('unexpected_keys',[])
    del encoder
    gc.collect()
    config=AutoConfig.from_pretrained(a.v72/'encoder_config',local_files_only=True)
    encoder=AutoModel.from_config(config,attn_implementation='eager')
    state=torch.load(a.v72/'best.pt',map_location='cpu',weights_only=True)
    encoder.load_state_dict({k[len('encoder.'):]:v for k,v in state.items() if k.startswith('encoder.')},strict=True)
    del state
    report['B_v72']=smoke(encoder,batch,legacy,observed_ids)
    require(report['A_original']['architecture']==report['B_v72']['architecture']
            and report['A_original']['head_sha256']==report['B_v72']['head_sha256'],
            'A/B architecture/initial heads mismatch')
    report['pass']=True
    print(json.dumps(report,ensure_ascii=False,indent=2))


if __name__=='__main__': main()
