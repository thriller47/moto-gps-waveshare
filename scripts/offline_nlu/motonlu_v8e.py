#!/usr/bin/env python3
"""Train V8e contextual action + BIO spans, without changing the shipped V7.2."""
import argparse
from collections import Counter
import json
import math
from pathlib import Path
import numpy as np
import torch
from torch import nn
from torch.utils.data import DataLoader
from transformers import AutoConfig, AutoModel, AutoTokenizer, get_cosine_schedule_with_warmup
from generate_dataset_v8e import ACTIONS, BIO, ROLES, validate
from evaluate_context_v8e import decode, evaluate_extra, project, choose_threshold, threshold_result
from motonlu_v6 import load_model, digest, atomic_save, seed, write_json
from word_decoder import decode_words

class ContextNLU(nn.Module):
    def __init__(self, encoder):
        super().__init__()
        self.encoder=encoder
        self.dropout=nn.Dropout(.1)
        self.action_head=nn.Linear(encoder.config.hidden_size,len(ACTIONS))
        self.token_head=nn.Linear(encoder.config.hidden_size,len(BIO))
    def forward(self,input_ids,attention_mask):
        hidden=self.encoder(input_ids=input_ids,attention_mask=attention_mask,return_dict=True).last_hidden_state
        return self.action_head(self.dropout(hidden[:,0])),self.token_head(self.dropout(hidden))

def rows_from(out):
    dataset=out/"dataset.jsonl"
    rows=[json.loads(line) for line in dataset.read_text(encoding="utf-8").splitlines()]
    audit=json.loads((out/"corpus_audit.json").read_text(encoding="utf-8"))
    if audit["sha256"]!=digest(dataset): raise ValueError("Corpus audit mismatch")
    validate(rows)
    return rows

def encode(row,tok,length):
    enc=tok(row["text"],padding="max_length",max_length=length,truncation=False,return_offsets_mapping=True)
    offsets=enc.pop("offset_mapping")
    if len(offsets)!=length: raise ValueError("Input too long: "+row["id"])
    labels=[-100 if a==b else 0 for a,b in offsets]
    for e in row["entities"]:
        ix=[i for i,(a,b) in enumerate(offsets) if a<b and a<e["end"] and b>e["start"]]
        if not ix: raise ValueError("Span missing in tokenizer: "+row["id"])
        for j,i in enumerate(ix):
            if labels[i]!=0: raise ValueError("Overlapping span tokens: "+row["id"])
            labels[i]=BIO.index(("B-" if j==0 else "I-")+e["role"])
    return dict(input_ids=torch.tensor(enc["input_ids"],dtype=torch.long),
                attention_mask=torch.tensor(enc["attention_mask"],dtype=torch.long),
                actions=torch.tensor(ACTIONS.index(row["action"]),dtype=torch.long),
                tokens=torch.tensor(labels,dtype=torch.long),offsets=offsets)

def predictions(model,tok,rows,length,batch):
    encoded=[encode(r,tok,length) for r in rows]
    model.eval()
    result=[]
    with torch.inference_mode():
        for start in range(0,len(rows),batch):
            group=encoded[start:start+batch]
            end=max(int(e["attention_mask"].sum()) for e in group)
            action,token=model(torch.stack([e["input_ids"][:end] for e in group]),
                               torch.stack([e["attention_mask"][:end] for e in group]))
            probs=action.softmax(-1)
            for i,e in enumerate(group):
                row=rows[start+i]
                p=int(probs[i].argmax())
                logits=token[i].cpu().numpy()
                spans=decode(row["text"],e["offsets"][:end],logits)
                conditioned=decode(row["text"],e["offsets"][:end],logits,ACTIONS[p])
                result.append(dict(action=ACTIONS[p],confidence=float(probs[i,p]),entities=spans,conditioned_entities=conditioned))
    return result

def metrics(rows,pred):
    assert len(rows)==len(pred) and rows
    exact=0; action_ok=0; false_action=0; rejects=0
    accepted=0; accepted_wrong=0
    roles={r:Counter() for r in ROLES}
    actions={a:Counter() for a in ACTIONS}
    errors=[]
    for row,p in zip(rows,pred):
        g={(e["role"],e["start"],e["end"]) for e in row["entities"]}
        s={(e["role"],e["start"],e["end"]) for e in p["entities"]}
        correct=row["action"]==p["action"]
        full=correct and g==s
        exact+=int(full); action_ok+=int(correct)
        actions[row["action"]]["count"]+=1
        actions[row["action"]]["action_ok"]+=int(correct)
        actions[row["action"]]["full_exact"]+=int(full)
        if row["action"]=="REJECT":
            rejects+=1; false_action+=int(p["action"]!="REJECT")
        if p["confidence"]>=.85 and p["action"]!="REJECT":
            accepted+=1; accepted_wrong+=int(not full)
        for role in ROLES:
            roles[role]["tp"]+=sum(a[0]==role for a in g&s)
            roles[role]["fp"]+=sum(a[0]==role for a in s-g)
            roles[role]["fn"]+=sum(a[0]==role for a in g-s)
        if not full:
            errors.append(dict(id=row["id"],text=row["text"],expected_action=row["action"],
                expected_entities=row["entities"],predicted=p))
    def f1(c):
        return 2*c["tp"]/max(1,2*c["tp"]+c["fp"]+c["fn"])
    total=Counter()
    for c in roles.values(): total.update(c)
    return dict(count=len(rows),full_exact=exact/len(rows),action_accuracy=action_ok/len(rows),
                span_f1=f1(total),role_f1={r:f1(c) for r,c in roles.items()},
                role_counts={r:dict(c) for r,c in roles.items()},
                actions={a:dict(c) for a,c in actions.items()},
                rejected=rejects,false_action_on_reject=false_action,
                confidence_threshold=.85,accepted=accepted,accepted_wrong=accepted_wrong),errors

def group_batches(loader,n):
    group=[]
    for batch in loader:
        group.append(batch)
        if len(group)==n:
            yield group;group=[]
    if group: yield group

def restore(out):
    tok=AutoTokenizer.from_pretrained(out/"tokenizer",use_fast=True,local_files_only=True)
    encoder=AutoModel.from_config(AutoConfig.from_pretrained(out/"encoder_config",local_files_only=True),
                                  attn_implementation="eager")
    return ContextNLU(encoder),tok

def train(args,rows):
    out=args.out
    source=args.source.resolve()
    if source==out.resolve() or source in out.resolve().parents or out.resolve() in source.parents:
        raise ValueError("V8e requires a separate directory")
    src=json.loads((source/"metadata.json").read_text(encoding="utf-8"))
    if src.get("experiment")!="v7.2" or src["dataset_sha256"]!=digest(source/"dataset.jsonl"):
        raise ValueError("Expected intact V7.2 training run")
    train_rows=[r for r in rows if r["split"]=="train"]
    val_rows=[r for r in rows if r["split"]=="validation"]
    meta=dict(experiment="v8e-contextual",actions=ACTIONS,bio=BIO,roles=ROLES,
        dataset_sha256=digest(out/"dataset.jsonl"),source_checkpoint_sha256=digest(source/"best.pt"),
        source_dataset_sha256=src["dataset_sha256"],epochs=args.epochs,batch=args.batch,
        accumulation=args.accumulation,length=args.length,lr=args.lr,head_lr=args.head_lr,
        freeze=args.freeze,seed=args.seed,warmup_ratio=.1,scheduler="cosine")
    seed(args.seed)
    if args.resume:
        if json.loads((out/"metadata.json").read_text(encoding="utf-8"))!=meta:
            raise ValueError("Resume requires identical settings, corpus and source")
        model,tok=restore(out)
    else:
        if any((out/n).exists() for n in ("metadata.json","best.pt","last.pt")):
            raise ValueError("Existing run: use --resume or new output")
        old,tok,_=load_model(source)
        model=ContextNLU(old.encoder)
        del old
        tok.save_pretrained(out/"tokenizer")
        model.encoder.config.save_pretrained(out/"encoder_config")
        write_json(out/"metadata.json",meta)
    if not tok.is_fast: raise ValueError("Fast tokenizer required")
    layers=model.encoder.transformer.layer
    if not 0<=args.freeze<=len(layers): raise ValueError("Invalid freeze count")
    for p in model.encoder.embeddings.parameters(): p.requires_grad=False
    for layer in layers[:args.freeze]:
        for p in layer.parameters(): p.requires_grad=False
    encoded=[]
    for r in train_rows:
        e=encode(r,tok,args.length);e.pop("offsets");encoded.append(e)
    action_counts=torch.bincount(torch.stack([e["actions"] for e in encoded]),minlength=len(ACTIONS)).float()
    token_counts=torch.bincount(torch.cat([e["tokens"][e["tokens"]>=0] for e in encoded]),minlength=len(BIO)).float()
    if (action_counts==0).any() or (token_counts==0).any():
        print("Coverage",action_counts.tolist(),token_counts.tolist(),flush=True)
    action_weights=(action_counts.sum()/action_counts.clamp(min=1)/len(ACTIONS)).clamp(.3,5.)
    token_weights=(token_counts.sum()/token_counts.clamp(min=1)/len(BIO)).clamp(.3,5.)
    action_loss=nn.CrossEntropyLoss(weight=action_weights,reduction="sum")
    token_loss=nn.CrossEntropyLoss(weight=token_weights,ignore_index=-100,reduction="sum")
    opt=torch.optim.AdamW([
        dict(params=[p for p in model.encoder.parameters() if p.requires_grad],lr=args.lr),
        dict(params=list(model.action_head.parameters())+list(model.token_head.parameters()),lr=args.head_lr)])
    updates_per_epoch=math.ceil(math.ceil(len(encoded)/args.batch)/args.accumulation)
    total=updates_per_epoch*args.epochs
    sched=get_cosine_schedule_with_warmup(opt,int(total*.1),total)
    first=1;best=(-1.,-1.);updates=0
    if args.resume:
        state=torch.load(out/"last.pt",map_location="cpu",weights_only=True)
        model.load_state_dict(state["model"]);opt.load_state_dict(state["optimizer"])
        sched.load_state_dict(state["scheduler"])
        first=state["epoch"]+1;best=tuple(state["best"]);updates=state["updates"]
        if updates!=(first-1)*updates_per_epoch or sched.last_epoch!=updates:
            raise ValueError("Inconsistent optimizer/scheduler checkpoint")
    print(json.dumps(dict(train=len(train_rows),validation=len(val_rows),
        updates_per_epoch=updates_per_epoch,total_updates=total,source=meta["source_checkpoint_sha256"])),flush=True)
    for epoch in range(first,args.epochs+1):
        seed(args.seed+epoch)
        loader=DataLoader(encoded,batch_size=args.batch,shuffle=True,num_workers=0,
                          generator=torch.Generator().manual_seed(args.seed+epoch))
        model.train();running=0.
        for step,group in enumerate(group_batches(loader,args.accumulation),1):
            # Normalize each head across the actual effective batch.
            ad=sum(float(action_weights[b["actions"]].sum()) for b in group)
            td=sum(float(token_weights[b["tokens"][b["tokens"]>=0]].sum()) for b in group)
            opt.zero_grad(set_to_none=True)
            for b in group:
                end=int(b["attention_mask"].sum(dim=1).max())
                a,t=model(b["input_ids"][:,:end],b["attention_mask"][:,:end])
                loss=action_loss(a,b["actions"])/max(ad,1.)+token_loss(
                    t.reshape(-1,len(BIO)),b["tokens"][:,:end].reshape(-1))/max(td,1.)
                loss.backward();running+=float(loss.item())
            nn.utils.clip_grad_norm_(model.parameters(),1.)
            opt.step();sched.step();updates+=1
            if step%10==0 or step==updates_per_epoch:
                print(f"epoch {epoch}/{args.epochs} update {step}/{updates_per_epoch} loss={running/step:.4f}",flush=True)
        score,errors=metrics(val_rows,predictions(model,tok,val_rows,args.length,args.batch))
        rank=(score["full_exact"],score["span_f1"])
        if rank>best:
            best=rank;atomic_save(model.state_dict(),out/"best.pt")
            write_json(out/"best_validation.json",score)
        atomic_save(model.state_dict(),out/f"epoch-{epoch}.pt")
        atomic_save(dict(epoch=epoch,model=model.state_dict(),optimizer=opt.state_dict(),
                         scheduler=sched.state_dict(),best=list(best),updates=updates),out/"last.pt")
        print(json.dumps(dict(epoch=epoch,validation=score,best=best,updates=updates),ensure_ascii=False),flush=True)

def evaluate(args,rows):
    out=args.out
    meta=json.loads((out/"metadata.json").read_text(encoding="utf-8"))
    if meta["dataset_sha256"]!=digest(out/"dataset.jsonl") or meta["bio"]!=BIO or meta["actions"]!=ACTIONS:
        raise ValueError("Model/corpus mismatch")
    model,tok=restore(out)
    model.load_state_dict(torch.load(out/"best.pt",map_location="cpu",weights_only=True))
    calibration=None
    for split in ("validation","v8a_validation","heldout","v8b_validation","v8b_blind","v8c_validation","v8c_blind","v8d_validation","v8d_blind","v8d_manual","blind","manual","regression"):
        suite=[r for r in rows if r["split"]==split]
        raw=predictions(model,tok,suite,meta["length"],args.batch)
        conditioned=[dict(action=p["action"],confidence=p["confidence"],entities=p["conditioned_entities"]) for p in raw]
        raw=[dict(action=p["action"],confidence=p["confidence"],entities=p["entities"]) for p in raw]
        historical=split in ("v8a_validation","heldout","v8b_validation","v8b_blind","regression")
        rpred,cpred,gpred,details,extra=evaluate_extra(suite,raw,conditioned,historical)
        sha=digest(out/"best.pt")
        if split=="validation":
            selected=choose_threshold(extra["joint_thresholds"])
            calibration=dict(split="validation",score="joint",target_risk=.01,target_correct_valid_coverage=.85,
                target_false_accept_reject=0,checkpoint_sha256=sha,selected=selected,
                note="Strict semantic validation only; null means gate unmet, no deployment threshold recommended.")
            write_json(out/"calibration.json",calibration)
        extra["validation_selected_threshold"]=None if calibration["selected"] is None else calibration["selected"]["threshold"]
        extra["at_validation_threshold"]=None if calibration["selected"] is None else threshold_result(extra["joint_thresholds"],calibration["selected"]["threshold"])
        for suffix,pred in (("",rpred),("_conditioned",cpred),("_guarded",gpred)):
            score,errors=metrics(suite,pred)
            score["checkpoint_sha256"]=sha
            score["historical_projection"]=historical
            if historical:
                # Not annotated in frozen references; do not imply an F1 of zero is a measured semantic error.
                score["role_f1"].pop("PREVIOUS_PLACE",None)
                score["role_counts"].pop("PREVIOUS_PLACE",None)
            write_json(out/f"{split}{suffix}_report.json",score)
            write_json(out/f"{split}{suffix}_errors.json",errors)
            if not suffix: print(json.dumps(dict(split=split,**score),ensure_ascii=False),flush=True)
        if not historical:
            # Also report operational metrics for new suites, explicitly ignoring previous-place metadata.
            ops=[dict(r,entities=project(r)["entities"]) for r in suite]
            for suffix,pred in (("raw",raw),("conditioned",conditioned),("guarded",gpred)):
                score,errors=metrics(ops,[project(p) for p in pred])
                score["checkpoint_sha256"]=sha
                score["role_f1"].pop("PREVIOUS_PLACE",None);score["role_counts"].pop("PREVIOUS_PLACE",None)
                write_json(out/f"{split}_operational_{suffix}_report.json",score)
        write_json(out/f"{split}_predictions.json",details)
        write_json(out/f"{split}_diagnostics.json",extra)

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("command",choices=["train","evaluate"])
    p.add_argument("--out",type=Path,required=True)
    p.add_argument("--source",type=Path,required=True)
    p.add_argument("--epochs",type=int,default=5)
    p.add_argument("--batch",type=int,default=8)
    p.add_argument("--accumulation",type=int,default=2)
    p.add_argument("--length",type=int,default=128)
    p.add_argument("--threads",type=int,default=6)
    p.add_argument("--freeze",type=int,default=3)
    p.add_argument("--seed",type=int,default=47)
    p.add_argument("--lr",type=float,default=1e-5)
    p.add_argument("--head-lr",type=float,default=1e-4)
    p.add_argument("--resume",action="store_true")
    args=p.parse_args()
    if min(args.epochs,args.batch,args.accumulation,args.length,args.threads)<1 or not all(
        math.isfinite(x) and x>0 for x in (args.lr,args.head_lr)):
        p.error("Invalid hyperparameters")
    torch.set_num_threads(args.threads)
    rows=rows_from(args.out)
    (train if args.command=="train" else evaluate)(args,rows)
if __name__=="__main__": main()
