#!/usr/bin/env python3
"""Train, evaluate and export the experimental two-head MotoNLU encoder."""
import argparse
import hashlib
import json
import random
import time
from pathlib import Path

import numpy as np
import torch
from torch import nn
from torch.utils.data import DataLoader
from transformers import AutoConfig, AutoModel, AutoTokenizer
from validate_dataset import validate
from word_decoder import decode_words

ROOT = Path(__file__).resolve().parent
BASE = "indigo-ai/BERTino"
REVISION = "90742427dedadb84c393de607c0d66785b59ef51"
SCHEMA = json.loads((ROOT / "schema.json").read_text(encoding="utf-8"))
TAGS = SCHEMA["tags"]
BIO = ["O"] + [p+"-"+r for r in SCHEMA["span_roles"] for p in ("B","I")]
MODE = SCHEMA["exclusive_tag_groups"][0]
GROUPS = SCHEMA["exclusive_tag_groups"]

def write_json(path, obj):
    path.write_text(json.dumps(obj, ensure_ascii=False, indent=2)+"\n", encoding="utf-8")

def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()

def seed(n):
    random.seed(n)
    np.random.seed(n)
    torch.manual_seed(n)

class MotoNLU(nn.Module):
    def __init__(self, encoder):
        super().__init__()
        self.encoder = encoder
        self.dropout = nn.Dropout(.1)
        self.token_head = nn.Linear(encoder.config.hidden_size, len(BIO))
        self.tag_head = nn.Linear(encoder.config.hidden_size, len(TAGS))

    def forward(self, input_ids, attention_mask):
        hidden = self.encoder(input_ids=input_ids, attention_mask=attention_mask,
                              return_dict=True).last_hidden_state
        return self.token_head(self.dropout(hidden)), self.tag_head(self.dropout(hidden[:, 0]))

def encode(row, tokenizer, length):
    enc = tokenizer(row["text"], padding="max_length", max_length=length,
                    truncation=False, return_offsets_mapping=True)
    offsets = enc.pop("offset_mapping")
    if len(offsets) != length:
        raise ValueError(f"{row['id']}: exceeds {length} tokens; refusing truncation")
    labels = [-100 if s == e else 0 for s,e in offsets]
    for ent in row["entities"]:
        indices = [i for i,(s,e) in enumerate(offsets)
                   if s < e and s < ent["end"] and e > ent["start"]]
        if not indices:
            raise ValueError(f"{row['id']}: entity not tokenized: {ent}")
        for k,i in enumerate(indices):
            if labels[i] != 0:
                raise ValueError(f"{row['id']}: overlapping token labels")
            labels[i] = BIO.index(("B-" if k==0 else "I-")+ent["role"])
    return dict(input_ids=torch.tensor(enc["input_ids"],dtype=torch.long),
                attention_mask=torch.tensor(enc["attention_mask"],dtype=torch.long),
                token_labels=torch.tensor(labels,dtype=torch.long),
                tag_labels=torch.tensor([float(t in row["tags"]) for t in TAGS]),
                offsets=offsets)

def decode(text, offsets, token_logits, tag_logits, decoder="token"):
    # Source offsets only, never reconstruct words from subword tokens.
    spans = []
    active = None
    for (s,e), idx in zip(offsets, np.argmax(token_logits,axis=-1)):
        if s == e:
            continue
        label = BIO[int(idx)]
        if label == "O":
            active = None
            continue
        prefix, role = label.split("-",1)
        if prefix == "I" and active is not None and active["role"] == role:
            active["end"] = e
            active["text"] = text[active["start"]:e]
        else:
            active = dict(role=role,start=s,end=e,text=text[s:e])
            spans.append(active)
    if decoder == "word":
        spans = decode_words(text, offsets, token_logits, BIO)
    probs = 1/(1+np.exp(-np.clip(tag_logits,-50,50)))
    tags = {t for t,p in zip(TAGS,probs) if p >= .5}
    # Enforce mutually exclusive groups; mode is mandatory; others may abstain.
    for group in GROUPS:
        best = max(group,key=lambda t:probs[TAGS.index(t)])
        tags.difference_update(group)
        if group == MODE or probs[TAGS.index(best)] >= .5:
            tags.add(best)
    if "NO_ACTION" in tags:
        tags = {"NO_ACTION"}
        spans = []
    return {"entities":spans,"tags":sorted(tags),
            "mode_confidence":float(max(probs[TAGS.index(t)] for t in MODE))}

def metrics(rows, predictions):
    def keys(entities):
        return {(e["role"],e["start"],e["end"]) for e in entities}
    tp=fp=fn=tag_tp=tag_fp=tag_fn=exact=span_exact=mode_exact=0
    by_role = {r:[0,0,0] for r in SCHEMA["span_roles"]}
    for row,p in zip(rows,predictions):
        a,b = keys(row["entities"]),keys(p["entities"])
        x,y = set(row["tags"]),set(p["tags"])
        tp+=len(a&b); fp+=len(b-a); fn+=len(a-b)
        tag_tp+=len(x&y); tag_fp+=len(y-x); tag_fn+=len(x-y)
        exact+=int(a==b and x==y)
        span_exact+=int(a==b)
        mode_exact+=int(x.intersection(MODE)==y.intersection(MODE))
        for role, counts in by_role.items():
            counts[0]+=sum(k[0]==role for k in a&b)
            counts[1]+=sum(k[0]==role for k in b-a)
            counts[2]+=sum(k[0]==role for k in a-b)
    def f1(t,p,n):
        return 2*t/max(1,2*t+p+n)
    n=len(rows)
    return dict(count=n,exact=exact/max(1,n),span_exact=span_exact/max(1,n),
                mode_accuracy=mode_exact/max(1,n),span_f1=f1(tp,fp,fn),
                span_precision=tp/max(1,tp+fp),span_recall=tp/max(1,tp+fn),
                tag_f1=f1(tag_tp,tag_fp,tag_fn),
                role_f1={r:f1(*v) if v[0]+v[2] else None for r,v in by_role.items()},
                role_support={r:v[0]+v[2] for r,v in by_role.items()},
                role_false_positives={r:v[1] for r,v in by_role.items()})

def predict(rows, tokenizer, length, runner, decoder="token"):
    predictions=[]
    for row in rows:
        enc=encode(row,tokenizer,length)
        start=time.perf_counter()
        # Skip trailing padding for v2; ONNX already has a dynamic sequence axis.
        end = int(enc["attention_mask"].sum()) if decoder == "word" else length
        token,tag=runner(enc["input_ids"][:end].unsqueeze(0),enc["attention_mask"][:end].unsqueeze(0))
        pred=decode(row["text"],enc["offsets"][:end],token[0],tag[0],decoder)
        pred["elapsed_ms"]=round((time.perf_counter()-start)*1000,2)
        predictions.append(pred)
    return predictions

def torch_runner(model):
    model.eval()
    def run(ids,mask):
        with torch.inference_mode():
            tok,tag=model(ids,mask)
        return tok.numpy(),tag.numpy()
    return run

def read_rows(args):
    validate(ROOT/"schema.json",args.dataset)
    return [json.loads(l) for l in args.dataset.read_text(encoding="utf-8").splitlines()]

def load_model(out):
    meta=json.loads((out/"metadata.json").read_text(encoding="utf-8"))
    if meta["bio"] != BIO or meta["tags"] != TAGS:
        raise ValueError("Checkpoint schema differs from current code")
    tokenizer=AutoTokenizer.from_pretrained(out/"tokenizer",use_fast=True,local_files_only=True)
    model=MotoNLU(AutoModel.from_config(AutoConfig.from_pretrained(out/"encoder_config",local_files_only=True),
                                        attn_implementation="eager"))
    state=torch.load(out/"best.pt",map_location="cpu",weights_only=True)
    model.load_state_dict(state)
    return model,tokenizer,meta

def atomic_save(obj,path):
    tmp=path.with_suffix(".tmp")
    torch.save(obj,tmp)
    tmp.replace(path)

def train(args):
    rows=read_rows(args)
    out=args.out
    out.mkdir(parents=True,exist_ok=True)
    train_rows=[r for r in rows if r["split"]=="train"]
    val_rows=[r for r in rows if r["split"]=="validation"]
    meta=dict(base=BASE,revision=REVISION,bio=BIO,tags=TAGS,length=args.length,
              seed=args.seed,freeze=args.freeze,batch=args.batch,lr=args.lr,
              dataset_sha256=digest(args.dataset),decoder=args.decoder)
    checkpoint=out/"last.pt"
    if args.resume:
        if not checkpoint.is_file():
            raise FileNotFoundError("No last.pt to resume")
        old=json.loads((out/"metadata.json").read_text(encoding="utf-8"))
        old.setdefault("decoder", "token")
        if old!=meta:
            raise ValueError("Resume requires identical dataset and settings (epochs may increase)")
        if not (out/"best.pt").is_file():
            raise FileNotFoundError("Missing best.pt")
    elif checkpoint.exists() or (out/"best.pt").exists():
        raise ValueError("Output already contains a run; use --resume or a new --out")
    seed(args.seed)
    if args.resume:
        model,tokenizer,_=load_model(out)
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
        {"params":list(model.token_head.parameters())+list(model.tag_head.parameters()),"lr":args.lr*5}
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
    loss_tag=nn.BCEWithLogitsLoss(pos_weight=tag_weight)
    counts=torch.bincount(torch.cat([r["token_labels"][r["token_labels"]>=0] for r in encoded]),
                          minlength=len(BIO)).float()
    weights=(counts.sum()/counts.clamp(min=1)/len(BIO)).clamp(.3,5)
    loss_token=nn.CrossEntropyLoss(ignore_index=-100,weight=weights)
    first=1
    best=(-1.,-1.)
    if args.resume:
        state=torch.load(checkpoint,map_location="cpu",weights_only=True)
        model.load_state_dict(state["model"])
        optimizer.load_state_dict(state["optimizer"])
        first=state["epoch"]+1
        best=tuple(state["best"])
    print(f"Train={len(train_rows)} validation={len(val_rows)}; trainable={sum(p.numel() for p in model.parameters() if p.requires_grad):,}",flush=True)
    for epoch in range(first,args.epochs+1):
        seed(args.seed+epoch)
        loader=DataLoader(encoded,batch_size=args.batch,shuffle=True,num_workers=0,
                          generator=torch.Generator().manual_seed(args.seed+epoch))
        model.train()
        running=0.
        for step,batch in enumerate(loader,1):
            optimizer.zero_grad(set_to_none=True)
            end = int(batch["attention_mask"].sum(dim=1).max()) if args.decoder == "word" else args.length
            token,tag=model(batch["input_ids"][:,:end],batch["attention_mask"][:,:end])
            loss=loss_token(token.reshape(-1,len(BIO)),batch["token_labels"][:,:end].reshape(-1))+loss_tag(tag,batch["tag_labels"])
            loss.backward()
            nn.utils.clip_grad_norm_(model.parameters(),1.)
            optimizer.step()
            running+=loss.item()
            if step%10==0 or step==len(loader):
                print(f"epoch {epoch}/{args.epochs} batch {step}/{len(loader)} loss={running/step:.4f}",flush=True)
        predictions=predict(val_rows,tokenizer,args.length,torch_runner(model),args.decoder)
        score=metrics(val_rows,predictions)
        rank=(score["exact"],(score["span_f1"]+score["tag_f1"])/2)
        if rank>best:
            best=rank
            atomic_save(model.state_dict(),out/"best.pt")
            write_json(out/"best_validation.json",score)
        atomic_save(dict(epoch=epoch,model=model.state_dict(),optimizer=optimizer.state_dict(),
                         best=list(best)),checkpoint)
        print(json.dumps({"epoch":epoch,"validation":score,"best":best}),flush=True)
    print("Training complete; best.pt selected only on validation.",flush=True)

def evaluate(args):
    rows=read_rows(args)
    model,tokenizer,meta=load_model(args.out)
    splits=["validation","regression"] if args.regression else ["validation"]
    report_dir = args.report_dir or args.out
    report_dir.mkdir(parents=True,exist_ok=True)
    for split in splits:
        subset=[r for r in rows if r["split"]==split]
        predictions=predict(subset,tokenizer,meta["length"],torch_runner(model),meta.get("decoder","token"))
        report=metrics(subset,predictions)
        write_json(report_dir/f"{split}_report.json",{"metrics":report,"cases":[{"expected":r,"predicted":p} for r,p in zip(subset,predictions)]})
        print(split,json.dumps(report),flush=True)
        for r,p in zip(subset,predictions):
            if split=="regression" or set(r["tags"])!=set(p["tags"]) or r["entities"]!=p["entities"]:
                print(r["text"],"\n expected:",r["tags"],r["entities"],"\n predicted:",p["tags"],p["entities"],flush=True)

def export(args):
    import onnx
    import onnxruntime as ort
    from onnxruntime.quantization import QuantType, quantize_dynamic
    rows=[r for r in read_rows(args) if r["split"]=="validation"]
    model,tokenizer,meta=load_model(args.out)
    model.eval()
    fp=args.out/"motonlu-fp32.onnx"
    quant=args.out/"motonlu-int8.onnx"
    e=encode(rows[0],tokenizer,meta["length"])
    torch.onnx.export(model,(e["input_ids"].unsqueeze(0),e["attention_mask"].unsqueeze(0)),
                      str(fp),input_names=["input_ids","attention_mask"],
                      output_names=["token_logits","tag_logits"],opset_version=17,
                      dynamo=False,dynamic_axes={"input_ids":{0:"batch",1:"sequence"},
                      "attention_mask":{0:"batch",1:"sequence"},
                      "token_logits":{0:"batch",1:"sequence"},"tag_logits":{0:"batch"}})
    onnx.checker.check_model(str(fp))
    # Gather quantizes embedding tables where supported by ORT; not all ops become INT8.
    quantize_dynamic(str(fp),str(quant),weight_type=QuantType.QInt8,
                     op_types_to_quantize=["MatMul","Gather"])
    onnx.checker.check_model(str(quant))
    opts=ort.SessionOptions()
    opts.intra_op_num_threads=args.threads
    def ort_runner(path):
        session=ort.InferenceSession(str(path),sess_options=opts,providers=["CPUExecutionProvider"])
        return lambda ids,mask: session.run(None,{"input_ids":ids.numpy(),"attention_mask":mask.numpy()})
    baseline=predict(rows,tokenizer,meta["length"],torch_runner(model),meta.get("decoder","token"))
    floats=predict(rows,tokenizer,meta["length"],ort_runner(fp),meta.get("decoder","token"))
    ints=predict(rows,tokenizer,meta["length"],ort_runner(quant),meta.get("decoder","token"))
    def parity(a,b):
        return sum(x["tags"]==y["tags"] and x["entities"]==y["entities"] for x,y in zip(a,b))/len(a)
    report=dict(pytorch=metrics(rows,baseline),onnx_fp32=metrics(rows,floats),
                onnx_int8=metrics(rows,ints),fp32_parity=parity(baseline,floats),
                int8_parity=parity(baseline,ints),fp32_bytes=fp.stat().st_size,
                int8_bytes=quant.stat().st_size,sha256=digest(quant))
    write_json(args.out/"export_report.json",report)
    print(json.dumps(report,indent=2),flush=True)
    if report["fp32_parity"]<.99 or report["int8_parity"]<.95:
        raise RuntimeError("Export parity below pilot threshold; do not integrate this artifact")
    print("Export parity gate passed. Accuracy and Android validation are separate gates.")

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command",choices=["train","evaluate","export"])
    parser.add_argument("--dataset",type=Path,required=True)
    parser.add_argument("--out",type=Path,required=True)
    parser.add_argument("--threads",type=int,default=6)
    parser.add_argument("--seed",type=int,default=47)
    parser.add_argument("--length",type=int,default=128)
    parser.add_argument("--batch",type=int,default=8)
    parser.add_argument("--epochs",type=int,default=5)
    parser.add_argument("--freeze",type=int,default=3)
    parser.add_argument("--lr",type=float,default=5e-5)
    parser.add_argument("--resume",action="store_true")
    parser.add_argument("--decoder",choices=["token","word"],default="token",help="Saved in training metadata; evaluation/export use checkpoint setting")
    parser.add_argument("--report-dir",type=Path,help="Keep comparative evaluation reports separate")
    parser.add_argument("--regression",action="store_true",help="Report held-out real cases; do not tune on them")
    args=parser.parse_args()
    if min(args.threads,args.batch,args.epochs,args.length)<1:
        parser.error("positive threads, batch, epochs and length required")
    torch.set_num_threads(args.threads)
    {"train":train,"evaluate":evaluate,"export":export}[args.command](args)

if __name__=="__main__":
    main()
