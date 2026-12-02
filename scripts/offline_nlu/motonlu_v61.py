#!/usr/bin/env python3
"""V6.1 controlled optimizer experiment; V6 model and raw selection unchanged."""
import argparse
import json
import math
from pathlib import Path
import shutil
from itertools import islice
from transformers import get_cosine_schedule_with_warmup
from motonlu_v6 import (BASE,REVISION,BIO,TAGS,ROLES,MotoNLU,AutoModel,AutoTokenizer,
                       torch,nn,DataLoader,seed,encode,read_rows,digest,load_model,
                       atomic_save,write_json,predict,metrics,torch_runner)

def accumulation_groups(loader,n):
    iterator=iter(loader)
    while True:
        group=list(islice(iterator,n))
        if not group:
            return
        yield group

def group_denominators(group,token_weights,role_weights):
    # Padding is ignored by both the denominator and CrossEntropyLoss.
    token=role=0.
    tags=0
    for batch in group:
        labels=batch["token_labels"]
        roles=batch["role_labels"]
        token+=token_weights[labels[labels>=0]].sum().item()
        role+=role_weights[roles[roles>=0]].sum().item()
        tags+=batch["tag_labels"].numel()
    return max(token,1.),max(tags,1),max(role,1.)

def prepare(source,out):
    if source.resolve()==out.resolve():
        raise ValueError("V6.1 must not use the V6 output directory")
    meta=json.loads((source/"metadata.json").read_text(encoding="utf-8"))
    if meta.get("experiment")!="v6" or not (source/"best.pt").is_file():
        raise ValueError("Expected the trained V6 source run")
    if digest(source/"dataset.jsonl")!=meta["dataset_sha256"]:
        raise ValueError("V6 source dataset differs from training metadata")
    out.mkdir(parents=True,exist_ok=True)
    for name in ("dataset.jsonl","stt.jsonl","novel.jsonl"):
        src=source/name
        dst=out/name
        if not src.is_file(): raise FileNotFoundError(src)
        if dst.exists():
            if digest(dst)!=digest(src):
                raise ValueError(f"Refusing to overwrite different {dst}")
        else:
            tmp=dst.with_suffix(".copying")
            shutil.copyfile(src,tmp)
            if digest(tmp)!=digest(src):
                raise ValueError(f"Copy mismatch: {src}")
            tmp.replace(dst)
        print(f"{name}: {digest(dst)}",flush=True)
    print("V6 dataset and suites preserved byte-for-byte",flush=True)

def train(args):
    rows=read_rows(args)
    out=args.out
    out.mkdir(parents=True,exist_ok=True)
    train_rows=[r for r in rows if r["split"]=="train"]
    val_rows=[r for r in rows if r["split"]=="validation"]
    meta=dict(base=BASE,revision=REVISION,bio=BIO,tags=TAGS,length=args.length,
              seed=args.seed,freeze=args.freeze,batch=args.batch,lr=args.lr,
              dataset_sha256=digest(args.dataset),decoder=args.decoder,roles=ROLES,experiment=getattr(args,"experiment","v6.1"),
              epochs=args.epochs,accumulation=args.accumulation,warmup_ratio=args.warmup_ratio,
              scheduler="cosine",head_lr_multiplier=5)
    init_from=getattr(args,"init_from",None)
    if init_from is not None:
        init_from=init_from.resolve()
        if init_from==out.resolve(): raise ValueError("Warm start must use a separate output directory")
        source_meta=json.loads((init_from/"metadata.json").read_text(encoding="utf-8"))
        if source_meta.get("experiment")!="v7.2" or source_meta["dataset_sha256"]!=digest(init_from/"dataset.jsonl"):
            raise ValueError("Expected an intact V7.2 source run")
        if any(source_meta.get(k)!=meta[k] for k in ("base","revision","bio","tags","roles","length","decoder","freeze")):
            raise ValueError("Warm-start checkpoint settings differ")
        meta["init_checkpoint_sha256"]=digest(init_from/"best.pt")
        meta["init_dataset_sha256"]=source_meta["dataset_sha256"]
    checkpoint=out/"last.pt"
    if args.resume:
        if not checkpoint.is_file():
            raise FileNotFoundError("No last.pt to resume")
        old=json.loads((out/"metadata.json").read_text(encoding="utf-8"))
        old.setdefault("decoder", "token")
        if old!=meta:
            raise ValueError("Resume requires identical dataset and settings, including the fixed scheduler horizon")
        if not (out/"best.pt").is_file():
            raise FileNotFoundError("Missing best.pt")
    elif checkpoint.exists() or (out/"best.pt").exists():
        raise ValueError("Output already contains a run; use --resume or a new --out")
    seed(args.seed)
    if args.resume:
        model,tokenizer,_=load_model(out)
    else:
        if init_from is not None:
            model,tokenizer,_=load_model(init_from)
        else:
            tokenizer=AutoTokenizer.from_pretrained(BASE,revision=REVISION,use_fast=True)
            model=MotoNLU(AutoModel.from_pretrained(BASE,revision=REVISION,attn_implementation="eager"))
        tokenizer.save_pretrained(out/"tokenizer")
        model.encoder.config.save_pretrained(out/"encoder_config")
        write_json(out/"metadata.json",meta)
    if not tokenizer.is_fast:
        raise ValueError("Fast tokenizer with offsets required")
    layers=model.encoder.transformer.layer
    if not 0<=args.freeze<=len(layers):
        raise ValueError("Invalid frozen layer count")
    for p in model.encoder.embeddings.parameters():
        p.requires_grad=False
    for layer in layers[:args.freeze]:
        for p in layer.parameters():
            p.requires_grad=False
    optimizer=torch.optim.AdamW([
        {"params":[p for p in model.encoder.parameters() if p.requires_grad],"lr":args.lr},
        {"params":list(model.token_head.parameters())+list(model.tag_head.parameters())+list(model.role_head.parameters()),"lr":args.lr*5}
    ])
    encoded=[]
    for row in train_rows:
        e=encode(row,tokenizer,args.length)
        e.pop("offsets")
        encoded.append(e)
    positive=torch.stack([r["tag_labels"] for r in encoded]).sum(0)
    if (positive==0).any():
        print("WARNING absent training tags:", [t for t,p in zip(TAGS,positive) if p==0],flush=True)
    tag_weight=((len(encoded)-positive)/positive.clamp(min=1)).clamp(1,12)
    loss_tag=nn.BCEWithLogitsLoss(pos_weight=tag_weight,reduction="sum")
    counts=torch.bincount(torch.cat([r["token_labels"][r["token_labels"]>=0] for r in encoded]),
                          minlength=len(BIO)).float()
    weights=(counts.sum()/counts.clamp(min=1)/len(BIO)).clamp(.3,5)
    loss_token=nn.CrossEntropyLoss(ignore_index=-100,weight=weights,reduction="sum")
    role_counts=torch.bincount(torch.cat([r["role_labels"][r["role_labels"]>=0] for r in encoded]),minlength=len(ROLES)).float()
    role_weights=(role_counts.sum()/role_counts.clamp(min=1)/len(ROLES)).clamp(.3,5)
    loss_role=nn.CrossEntropyLoss(ignore_index=-100,weight=role_weights,reduction="sum")
    batches_per_epoch=math.ceil(len(encoded)/args.batch)
    updates_per_epoch=math.ceil(batches_per_epoch/args.accumulation)
    total_updates=updates_per_epoch*args.epochs
    warmup_updates=int(total_updates*args.warmup_ratio)
    scheduler=get_cosine_schedule_with_warmup(optimizer,warmup_updates,total_updates)
    first=1
    best=(-1.,-1.)
    updates=0
    print(json.dumps(dict(schedule="cosine",updates_per_epoch=updates_per_epoch,
                          total_updates=total_updates,warmup_updates=warmup_updates,
                          max_encoder_lr=args.lr,max_heads_lr=args.lr*5)),flush=True)
    if args.resume:
        state=torch.load(checkpoint,map_location="cpu",weights_only=True)
        model.load_state_dict(state["model"])
        optimizer.load_state_dict(state["optimizer"])
        scheduler.load_state_dict(state["scheduler"])
        updates=state["updates"]
        first=state["epoch"]+1
        if updates!=(first-1)*updates_per_epoch or scheduler.last_epoch!=updates:
            raise ValueError("Inconsistent optimizer/scheduler checkpoint")
        best=tuple(state["best"])
    if init_from is not None and not args.resume:
        score=metrics(val_rows,predict(val_rows,tokenizer,args.length,torch_runner(model),args.decoder))
        best=(score["full_exact"],(score["span_f1"]+score["tag_f1"]+(score["rejected_f1"] or 0))/3)
        atomic_save(model.state_dict(),out/"best.pt")
        atomic_save(model.state_dict(),out/"epoch-0.pt")
        write_json(out/"best_validation.json",score)
        write_json(out/"baseline_validation.json",score)
        print(json.dumps({"epoch":0,"validation":score,"best":best,"init_checkpoint_sha256":meta["init_checkpoint_sha256"]}),flush=True)
    print(f"Train={len(train_rows)} validation={len(val_rows)}; trainable={sum(p.numel() for p in model.parameters() if p.requires_grad):,}",flush=True)
    for epoch in range(first,args.epochs+1):
        seed(args.seed+epoch)
        loader=DataLoader(encoded,batch_size=args.batch,shuffle=True,num_workers=0,
                          generator=torch.Generator().manual_seed(args.seed+epoch))
        model.train()
        running=0.
        for step,group in enumerate(accumulation_groups(loader,args.accumulation),1):
            # Each head is normalized across the entire effective batch,
            # including the final short group; not the mean of microbatch means.
            token_denom,tag_denom,role_denom=group_denominators(group,weights,role_weights)
            optimizer.zero_grad(set_to_none=True)
            group_loss=0.
            for batch in group:
                end=int(batch["attention_mask"].sum(dim=1).max())
                token,tag,role=model(batch["input_ids"][:,:end],batch["attention_mask"][:,:end])
                labels=batch["token_labels"][:,:end].reshape(-1)
                targets=batch["role_labels"][:,:end].reshape(-1)
                loss=(loss_token(token.reshape(-1,len(BIO)),labels)/token_denom
                      +loss_tag(tag,batch["tag_labels"])/tag_denom
                      +loss_role(role.reshape(-1,len(ROLES)),targets)/role_denom)
                loss.backward()
                group_loss+=loss.item()
            nn.utils.clip_grad_norm_(model.parameters(),1.)
            optimizer.step()
            scheduler.step()
            updates+=1
            running+=group_loss
            if step%10==0 or step==updates_per_epoch:
                lr=scheduler.get_last_lr()
                print(f"epoch {epoch}/{args.epochs} update {step}/{updates_per_epoch} loss={running/step:.4f} next_lr_encoder={lr[0]:.8g} next_lr_heads={lr[1]:.8g}",flush=True)
        if updates!=epoch*updates_per_epoch:
            raise RuntimeError("Unexpected update count")
        predictions=predict(val_rows,tokenizer,args.length,torch_runner(model),args.decoder)
        score=metrics(val_rows,predictions)
        rank=(score["full_exact"],(score["span_f1"]+score["tag_f1"]+(score["rejected_f1"] or 0))/3)
        if rank>best:
            best=rank
            atomic_save(model.state_dict(),out/"best.pt")
            write_json(out/"best_validation.json",score)
        atomic_save(model.state_dict(),out/f"epoch-{epoch}.pt")
        atomic_save(dict(epoch=epoch,model=model.state_dict(),optimizer=optimizer.state_dict(),
                         best=list(best),scheduler=scheduler.state_dict(),updates=updates),checkpoint)
        print(json.dumps({"epoch":epoch,"validation":score,"best":best,"updates":updates,"next_lr":scheduler.get_last_lr(),"train_loss":running/updates_per_epoch}),flush=True)
    print("Training complete; best.pt selected only on validation.",flush=True)

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command",choices=["prepare","train"])
    parser.add_argument("--out",type=Path,required=True)
    parser.add_argument("--source",type=Path,required=True)
    parser.add_argument("--dataset",type=Path,required=True)
    parser.add_argument("--threads",type=int,default=6)
    parser.add_argument("--seed",type=int,default=47)
    parser.add_argument("--length",type=int,default=128)
    parser.add_argument("--batch",type=int,default=8)
    parser.add_argument("--epochs",type=int,default=5)
    parser.add_argument("--freeze",type=int,default=3)
    parser.add_argument("--lr",type=float,default=2e-5)
    parser.add_argument("--accumulation",type=int,default=2)
    parser.add_argument("--warmup-ratio",type=float,default=.1)
    parser.add_argument("--resume",action="store_true")
    parser.add_argument("--decoder",choices=["word"],default="word")
    args=parser.parse_args()
    if min(args.threads,args.batch,args.epochs,args.length,args.accumulation)<1 or not 0<=args.warmup_ratio<1 or not math.isfinite(args.lr) or args.lr<=0:
        parser.error("Invalid training parameters")
    if args.dataset.resolve()!=(args.out/"dataset.jsonl").resolve():
        parser.error("Expected the V6.1 copied dataset")
    torch.set_num_threads(args.threads)
    prepare(args.source,args.out)
    if args.command=="train":
        train(args)

if __name__=="__main__":
    main()
