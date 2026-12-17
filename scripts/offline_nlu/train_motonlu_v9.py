#!/usr/bin/env python3
"""Matched V9 A/B optimizer smoke and frozen expanded-validation training."""
import argparse
import gc
import json
import math
from pathlib import Path
import time

import torch

from build_unified_v9 import load, require
from motonlu_v9 import UnifiedNLU, encode, collate, INTENTS, BIO, PREFERENCES
from evaluate_v9 import decode_bio, metrics
from v9_training import groups, order_for_epoch, make_optimizer, make_scheduler, update, parameter_hash
from v9f4_schedule import train_spec, validation_updates, slices
from v9g_schedule import experiment_for_args, normalized_train_spec, schedule_fields

SEED = 47
EPOCHS = 3
BATCH = 8
ACCUM = 2
VALIDATION_SHA = 'a255c864459ac489d7ea2a2deee557a4c719840095d39a09e0a782344cb9eb93'
VALIDATION_COUNT = 195
INITIAL_HEAD_SHA = 'c6c217b992419ef072ef6f2f3dd14e670fc26242a87529b189cbac53392a51a4'


def validation_source(a, files):
    if experiment_for_args(a):
        from prepare_v9g1 import NORMALIZED_VAL_SHA
        require(a.validation_dir is None,'Normalized experiment uses only its pinned normalized validation')
        return a.pilot/'validation.jsonl', NORMALIZED_VAL_SHA, VALIDATION_COUNT
    if a.mode == 'smoke':
        require(a.validation_dir is None, 'Smoke uses the original pinned pilot validation')
        return a.pilot / 'validation.jsonl', *files['validation.jsonl']
    require(a.validation_dir is not None, 'Training requires --validation-dir pointing to validation-v9d1')
    return a.validation_dir / 'validation.jsonl', VALIDATION_SHA, VALIDATION_COUNT


def evaluate(model, rows, encoded, pad_id):
    model.eval()
    predictions = []
    with torch.inference_mode():
        for start in range(0,len(rows),BATCH):
            chunk=encoded[start:start+BATCH]
            b=collate(chunk,pad_id)
            i,e,p=model(b['input_ids'],b['attention_mask'])
            require(all(torch.isfinite(x).all().item() for x in (i,e,p)), 'Nonfinite prediction')
            for j,enc in enumerate(chunk):
                row=rows[start+j]
                labels=[BIO[k] for k in e[j,:len(enc['offsets'])].argmax(-1).tolist()]
                entities,issues=decode_bio(row['text'],enc['offsets'],labels)
                predictions.append(dict(id=row['id'],intent=INTENTS[int(i[j].argmax())],
                                        entities=entities,bio_issues=issues,
                                        preferences=[name for name,logit in zip(PREFERENCES,p[j]) if float(logit)>=0]))
    return metrics(rows,predictions,INTENTS)


def initialize(variant, a, tok, observed):
    from transformers import AutoConfig, AutoModel
    from preflight_motonlu_v9 import BASE, REVISION, HEAD_SEED, architecture, head_hash
    torch.manual_seed(SEED)
    if variant=='A':
        enc,info=AutoModel.from_pretrained(BASE,revision=REVISION,local_files_only=not a.allow_download,
                    attn_implementation='eager',output_loading_info=True)
        require(not any(info.get(k) for k in ('missing_keys','mismatched_keys','error_msgs')), 'Incomplete original encoder')
    else:
        config=AutoConfig.from_pretrained(a.v72/'encoder_config',local_files_only=True)
        enc=AutoModel.from_config(config,attn_implementation='eager')
        state=torch.load(a.v72/'best.pt',map_location='cpu',weights_only=True)
        enc.load_state_dict({k[8:]:v for k,v in state.items() if k.startswith('encoder.')},strict=True)
        del state
    shape=architecture(enc,tok,observed)
    model=UnifiedNLU(enc,head_seed=HEAD_SEED)
    require(sum(p.numel() for p in model.parameters())==67633226,'Unexpected parameter count')
    return model,shape,head_hash(model)


def run_epoch(model,optimizer,scheduler,encoded,pad_id,epoch,limit=None):
    order=order_for_epoch(len(encoded),SEED,epoch)
    torch.manual_seed(SEED+epoch)
    reports=[]
    start=time.monotonic()
    for number,group in enumerate(groups(order,BATCH,ACCUM),1):
        batches=[collate([encoded[i] for i in ix],pad_id) for ix in group]
        report=update(model,optimizer,scheduler,batches)
        reports.append(report)
        if number%100==0 or limit is not None:
            print(json.dumps(dict(epoch=epoch,update=number,seconds=round(time.monotonic()-start,2),**report)),flush=True)
        if limit is not None and number==limit: break
    return reports


def run_window(model,optimizer,scheduler,encoded,pad_id,start,end):
    """Resume within a data pass using the saved CPU RNG state."""
    require(scheduler.last_epoch==start,'Window scheduler mismatch')
    reports=[]; started=time.monotonic()
    for data_pass,first,last in slices(len(encoded),start,end):
        order=order_for_epoch(len(encoded),SEED,data_pass)
        if first==0:
            torch.manual_seed(SEED+data_pass)
        for group in list(groups(order,BATCH,ACCUM))[first:last]:
            batches=[collate([encoded[i] for i in ix],pad_id) for ix in group]
            report=update(model,optimizer,scheduler,batches)
            reports.append(report)
            number=start+len(reports)
            if number%100==0 or number==end:
                print(json.dumps(dict(data_pass=data_pass,update=number,
                    seconds=round(time.monotonic()-started,2),**report)),flush=True)
    require(len(reports)==end-start,'Incorrect number of optimizer calls')
    return reports


def summary(m):
    return {k:v for k,v in m.items() if k not in ('errors','confusion','per_intent')}


def smoke(a,tok,encoded,val,val_encoded,observed):
    from preflight_motonlu_v9 import head_hash
    result={}
    for variant in (('B',) if experiment_for_args(a) else ('A','B')):
        model,shape,head=initialize(variant,a,tok,observed)
        before=parameter_hash(model.encoder)
        optimizer=make_optimizer(model)
        scheduler=make_scheduler(optimizer,1,4)
        updates=run_epoch(model,optimizer,scheduler,encoded,tok.pad_token_id,1,limit=4)
        require(len(updates)==4 and updates[-1]['next_lr']==[0.,0.],'Smoke schedule mismatch')
        require(parameter_hash(model.encoder)!=before and head_hash(model)!=head,'Encoder or heads did not update')
        m=evaluate(model,val,val_encoded,tok.pad_token_id)
        result[variant]=dict(architecture=shape,initial_head_sha256=head,updates=updates,
                             encoder_changed=True,heads_changed=True,validation=summary(m))
        del model,optimizer,scheduler
        gc.collect()
    if not experiment_for_args(a):
        require(result['A']['architecture']==result['B']['architecture'] and
                result['A']['initial_head_sha256']==result['B']['initial_head_sha256'],'A/B mismatch')
        require([u['supervised'] for u in result['A']['updates']]==[u['supervised'] for u in result['B']['updates']],'Batch mismatch')
    else:
        require(result['B']['initial_head_sha256']==INITIAL_HEAD_SHA,'Initial head fingerprint differs')
    print(json.dumps(dict(mode='smoke',checkpoint_saved=False,
                          note='Four optimizer calls per encoder, compressed schedule, not a model comparison.',**result,**{'pass':True}),indent=2),flush=True)


def atomic_save(obj,path):
    tmp=path.with_suffix('.tmp')
    torch.save(obj,tmp)
    tmp.replace(path)


def train(a,tok,encoded,val,val_encoded,observed,hashes):
    experiment=experiment_for_args(a)
    from prepare_v9g1 import NORMALIZED_VAL_SHA
    require(len(val)==VALIDATION_COUNT and hashes['validation.jsonl']==(NORMALIZED_VAL_SHA if experiment else VALIDATION_SHA),'Training requires frozen expanded validation')
    require(a.out is not None and a.variant in ('A','B'),'Specify --out and --variant A or B')
    from preflight_motonlu_v9 import REVISION,V72_CHECKPOINT,file_hash
    from transformers import __version__ as transformers_version
    a.out.mkdir(parents=True,exist_ok=True)
    model,shape,head=initialize(a.variant,a,tok,observed)
    require(head==INITIAL_HEAD_SHA,'Initial head fingerprint differs from verified preflight')
    reduced=4000 if experiment else getattr(a,'reduced_size',None)
    budget=getattr(a,'budget','epochs')
    checkpoints=validation_updates(len(encoded),budget)
    steps=math.ceil(len(encoded)/(BATCH*ACCUM)); total=checkpoints[-1]; warmup=int(.1*total)
    meta=dict(variant=a.variant,source_revision=REVISION,source_checkpoint=V72_CHECKPOINT if a.variant=='B' else None,
              data_sha256=hashes,architecture=shape,initial_head_sha256=head,epochs=EPOCHS,seed=SEED,
              batch=BATCH,accumulation=ACCUM,encoder_lr=2e-5,head_lr=1e-4,weight_decay=.01,
              warmup_updates=warmup,total_updates=total,threads=a.threads,torch=torch.__version__,
              transformers=transformers_version,validation_count=len(val),experiment='v9d2-expanded-authored')
    if reduced is not None:
        meta.update(experiment='v9f4-reduced',reduced_size=reduced,budget=budget,
                    validation_updates=checkpoints,data_pass_updates=steps,
                    data_passes_touched=(total+steps-1)//steps, data_pass_equivalents=total/steps)
    if experiment:
        meta.update(schedule_fields(experiment,len(encoded),budget))
    meta_path=a.out/'metadata.json'; last=a.out/'last.pt'; best_path=a.out/'best.pt'
    optimizer=make_optimizer(model); scheduler=make_scheduler(optimizer,warmup,total)
    first=1; best=None; best_epoch=None; train_seconds=0.
    if a.resume:
        require(meta_path.is_file() and last.is_file() and (reduced is not None or best_path.is_file()),'Missing resume artifacts')
        require(json.loads(meta_path.read_text())==meta,'Resume metadata mismatch')
        ck=torch.load(last,map_location='cpu',weights_only=True)
        model.load_state_dict(ck['model']); optimizer.load_state_dict(ck['optimizer']); scheduler.load_state_dict(ck['scheduler'])
        first=ck['epoch']+1; best=tuple(ck['best']); best_epoch=ck['best_epoch']
        require(1<=best_epoch<first<=EPOCHS+1,'Invalid resume stage')
        if reduced is not None:
            snapshot=a.out/f'best-stage-{best_epoch}.pt'
            require(snapshot.is_file() and file_hash(snapshot)==ck['best_sha256'],'Resume best checkpoint mismatch')
            torch.set_rng_state(ck['rng_state'])
            train_seconds=ck['train_seconds']
        del ck
        require(scheduler.last_epoch==checkpoints[first-2],'Resume scheduler mismatch')
    else:
        require(not any(a.out.iterdir()),'Output must be empty; use a new directory or --resume')
        meta_path.write_text(json.dumps(meta,indent=2)+'\n')
        tok.save_pretrained(a.out/'tokenizer'); model.encoder.config.save_pretrained(a.out/'encoder_config')
    for epoch in range(first,EPOCHS+1):
        start=checkpoints[epoch-2] if epoch>1 else 0
        end=checkpoints[epoch-1]
        started=time.monotonic()
        reports=(run_window(model,optimizer,scheduler,encoded,tok.pad_token_id,start,end)
                 if budget=='matched' else run_epoch(model,optimizer,scheduler,encoded,tok.pad_token_id,epoch))
        train_seconds+=time.monotonic()-started
        require(len(reports)==end-start and scheduler.last_epoch==end,'Optimizer update count mismatch')
        m=evaluate(model,val,val_encoded,tok.pad_token_id)
        # Provisional selection on authored validation only; prefer fewer false executable intents on ties.
        score=(m['macro_known_full_exact'],-m['counters'].get('false_executable_intent',0),m['intent_macro_f1'])
        if best is None or score>best:
            best=score; best_epoch=epoch
            target=a.out/f'best-stage-{epoch}.pt' if reduced is not None else best_path
            atomic_save(model.state_dict(),target)
        (a.out/f'validation-epoch-{epoch}.json').write_text(json.dumps(m,ensure_ascii=False,indent=2)+'\n')
        snapshot=dict(epoch=epoch,best=list(best),best_epoch=best_epoch,model=model.state_dict(),
                      optimizer=optimizer.state_dict(),scheduler=scheduler.state_dict())
        if reduced is not None:
            snapshot.update(rng_state=torch.get_rng_state(),train_seconds=train_seconds,best_sha256=file_hash(a.out/f'best-stage-{best_epoch}.pt'))
        atomic_save(snapshot,last)
        del snapshot
        print(json.dumps(dict(epoch=epoch,validation=summary(m),best=best,best_epoch=best_epoch,next_lr=scheduler.get_last_lr()),indent=2),flush=True)
    require(best_epoch is not None,'No selected checkpoint')
    selected_path=a.out/f'best-stage-{best_epoch}.pt' if reduced is not None else best_path
    require(selected_path.is_file(),'Missing selected checkpoint')
    model.load_state_dict(torch.load(selected_path,map_location='cpu',weights_only=True),strict=True)
    if reduced is not None:
        # Copy exact bytes so resume and final provenance agree with the snapshot.
        import shutil
        tmp=best_path.with_suffix('.tmp')
        shutil.copyfile(selected_path,tmp); tmp.replace(best_path)
    selected=evaluate(model,val,val_encoded,tok.pad_token_id)
    selected_score=(selected['macro_known_full_exact'],-selected['counters'].get('false_executable_intent',0),selected['intent_macro_f1'])
    require(selected_score==best,'Selected checkpoint score differs from saved best; inspect resume artifacts')
    result=dict(variant=a.variant,metadata=meta,best_epoch=best_epoch,best_checkpoint_sha256=file_hash(best_path),
                validation=selected,note='Authored selection validation, not independent blind evaluation')
    if reduced is not None:
        result.update(optimizer_seconds=round(train_seconds,2),best_update=checkpoints[best_epoch-1])
    report=a.out/'training-report.json'
    tmp=report.with_suffix('.tmp'); tmp.write_text(json.dumps(result,ensure_ascii=False,indent=2)+'\n'); tmp.replace(report)
    print(json.dumps(dict(variant=a.variant,best_epoch=best_epoch,checkpoint_sha256=result['best_checkpoint_sha256'],validation=summary(selected)),indent=2),flush=True)


def main():
    from transformers import AutoTokenizer
    from preflight_motonlu_v9 import BASE,REVISION,V72_CHECKPOINT,V72_DATASET,FILES,file_hash
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('mode',choices=('smoke','train')); p.add_argument('--pilot',type=Path,required=True)
    p.add_argument('--v72',type=Path,required=True); p.add_argument('--threads',type=int,default=6)
    p.add_argument('--variant',choices=('A','B')); p.add_argument('--out',type=Path)
    p.add_argument('--resume',action='store_true'); p.add_argument('--allow-download',action='store_true')
    p.add_argument('--validation-dir',type=Path)
    p.add_argument('--reduced-size',type=int,choices=(10000,12000))
    normalized=p.add_mutually_exclusive_group()
    normalized.add_argument('--v9g1',action='store_true',help='Pinned 4000-row normalized candidate; B only, epochs budget')
    normalized.add_argument('--v9g2',action='store_true',help='Same V9g.1 corpus; B only, requires --budget matched')
    p.add_argument('--budget',choices=('epochs','matched'),default='epochs')
    a=p.parse_args()
    require(a.reduced_size is None or a.mode=='train' and a.variant=='B',
            'Reduced training requires train --variant B')
    experiment=experiment_for_args(a)
    if experiment:
        train_hash,train_count=normalized_train_spec(a)
    else:
        train_hash,train_count=train_spec(a.reduced_size,a.budget,FILES['train.jsonl'][0])
    require(a.threads>=1,'Invalid threads')
    if a.mode=='smoke': require(not a.resume and a.out is None and a.variant is None,'Smoke runs without variant or output files')
    else: require(a.out is not None and a.variant is not None and (experiment or a.validation_dir is not None),'Training requires --variant, --out and validation source')
    val_path,val_hash,val_count=validation_source(a,FILES)
    if a.mode=='train':
        protected=tuple(p.resolve() for p in (a.pilot,a.v72,a.validation_dir) if p is not None)
        require(not any(a.out.resolve()==p or p in a.out.resolve().parents for p in protected),'Output must be outside frozen input directories')
    torch.set_num_threads(a.threads)
    meta=json.loads((a.v72/'metadata.json').read_text())
    require(meta.get('experiment')=='v7.2' and meta.get('base')==BASE and meta.get('revision')==REVISION and meta.get('dataset_sha256')==V72_DATASET,'V7.2 metadata mismatch')
    require(file_hash(a.v72/'best.pt')==V72_CHECKPOINT,'V7.2 checkpoint mismatch')
    tok=AutoTokenizer.from_pretrained(BASE,revision=REVISION,use_fast=True,local_files_only=not a.allow_download)
    old=AutoTokenizer.from_pretrained(a.v72/'tokenizer',use_fast=True,local_files_only=True)
    require(tok.is_fast and old.is_fast and tok.get_vocab()==old.get_vocab() and tok.all_special_ids==old.all_special_ids and tok.pad_token_id==old.pad_token_id,'Tokenizer mismatch')
    raw={}; data={}; observed=set(); hashes={}
    sources={'train.jsonl':(a.pilot/'train.jsonl',train_hash,train_count),
             'validation.jsonl':(val_path,val_hash,val_count)}
    for name,(path,h,n) in sources.items():
        rows=load(path.read_bytes(),h); require(len(rows)==n,'Unexpected split count')
        if experiment:
            from stt_normalize import normalize_row
            require(all(normalize_row(r)==r for r in rows),'Normalized experiment requires normalized rows and spans')
        enc=[]
        for r in rows:
            x=encode(r,tok); require(x==encode(r,old),'Tokenization mismatch: '+r['id'])
            observed.update(x['input_ids']); enc.append(x)
        raw[name]=rows; data[name]=enc; hashes[name]=h
    args=(a,tok,data['train.jsonl'],raw['validation.jsonl'],data['validation.jsonl'],observed)
    if a.mode=='smoke': smoke(*args)
    else: train(*args,hashes)


if __name__=='__main__': main()
