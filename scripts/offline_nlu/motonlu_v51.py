#!/usr/bin/env python3
"""MotoNLU v4: consistent rejected annotations and full-output selection."""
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
from motonlu import decode as decode_v2, metrics as metrics_v2

ROOT = Path(__file__).resolve().parent
BASE = "indigo-ai/BERTino"
REVISION = "90742427dedadb84c393de607c0d66785b59ef51"
SCHEMA = json.loads((ROOT / "schema_v3.json").read_text(encoding="utf-8"))
TAGS = SCHEMA["tags"]
BIO = ["O", "B-LOCATION", "I-LOCATION", "B-DURATION", "I-DURATION"]
ROLES = [r for r in SCHEMA["span_roles"] if r != "DURATION"]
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
        self.role_head = nn.Linear(encoder.config.hidden_size, len(ROLES))

    def forward(self, input_ids, attention_mask):
        hidden = self.encoder(input_ids=input_ids, attention_mask=attention_mask,
                              return_dict=True).last_hidden_state
        return self.token_head(self.dropout(hidden)), self.tag_head(self.dropout(hidden[:, 0])), self.role_head(self.dropout(hidden))

def encode(row, tokenizer, length):
    enc = tokenizer(row["text"], padding="max_length", max_length=length,
                    truncation=False, return_offsets_mapping=True)
    offsets = enc.pop("offset_mapping")
    if len(offsets) != length:
        raise ValueError(f"{row['id']}: exceeds {length} tokens; refusing truncation")
    labels = [-100 if s == e else 0 for s,e in offsets]
    roles = [-100] * length
    for ent in row["entities"]:
        indices = [i for i,(s,e) in enumerate(offsets)
                   if s < e and s < ent["end"] and e > ent["start"]]
        if not indices:
            raise ValueError(f"{row['id']}: entity not tokenized: {ent}")
        for k,i in enumerate(indices):
            if labels[i] != 0:
                raise ValueError(f"{row['id']}: overlapping token labels")
            kind = "DURATION" if ent["role"] == "DURATION" else "LOCATION"
            labels[i] = BIO.index(("B-" if k==0 else "I-")+kind)
            if kind == "LOCATION": roles[i] = ROLES.index(ent["role"])
    return dict(input_ids=torch.tensor(enc["input_ids"],dtype=torch.long),
                attention_mask=torch.tensor(enc["attention_mask"],dtype=torch.long),
                token_labels=torch.tensor(labels,dtype=torch.long),
                tag_labels=torch.tensor([float(t in row["tags"]) for t in TAGS]),
                role_labels=torch.tensor(roles,dtype=torch.long), offsets=offsets)

def decode(text, offsets, token_logits, tag_logits, role_logits):
    spans = decode_words(text, offsets, token_logits, BIO)
    for ent in spans:
        if ent["role"] == "LOCATION":
            indices = [i for i,(a,b) in enumerate(offsets) if a<b and a<ent["end"] and b>ent["start"]]
            scores = np.asarray(role_logits)[indices].mean(axis=0)
            ent["role"] = ROLES[int(scores.argmax())]
    p = decode_v2(text, offsets, np.zeros((len(offsets),9)), tag_logits)
    tags=set(p["tags"])
    rejected=[e for e in spans if e["role"]=="REJECTED_LOCATION"]
    active=[e for e in spans if e["role"]!="REJECTED_LOCATION"]
    issues=[]
    if "NO_ACTION" in tags:
        active=[]; rejected=[]
    else:
        if sum(e["role"]=="DESTINATION" for e in active)!=int("POINT_TO_POINT" in tags):
            issues.append("destination_count")
        if sum(e["role"]=="STOP_LOCATION" for e in active)>1:
            issues.append("multiple_service_locations")
        if sum(e["role"]=="DURATION" for e in active)>1:
            issues.append("multiple_durations")
        if any(e["role"]=="STOP_LOCATION" for e in active) and ("MIDPOINT" in tags or "SERVICE_ALONG_ROUTE" not in tags or not any(t.startswith("POI_") for t in tags)):
            issues.append("service_anchor_conflict")
        if "NEARBY_SERVICE" in tags and (active or not any(t.startswith("POI_") for t in tags)):
            issues.append("nearby_conflict")
        if "HIGHWAY_THRESHOLD" in tags and ("AVOID_HIGHWAYS" not in tags or not any(e["role"]=="DURATION" for e in active)):
            issues.append("threshold_conflict")
    # Scores are diagnostic, not calibrated probabilities of correctness.
    # Never select an arbitrary destination or merge adjacent names.
    if "NEARBY_SERVICE" in tags and "SERVICE_ALONG_ROUTE" in tags:
        issues.append("nearby_along_route_conflict")
    if "SERVICE_ALONG_ROUTE" in tags and not any(t.startswith("POI_") for t in tags):
        issues.append("service_without_category")
    if "MIDPOINT" in tags and "SERVICE_ALONG_ROUTE" not in tags:
        issues.append("midpoint_without_service")
    return dict(tags=p["tags"],entities=active,rejected=rejected,issues=issues,
                requires_confirmation=bool(issues),mode_confidence=p["mode_confidence"])

def metrics(rows,predictions):
    active=[dict(r,entities=[e for e in r["entities"] if e["role"]!="REJECTED_LOCATION"]) for r in rows]
    m=metrics_v2(active,predictions)
    tp=fp=fn=0
    boundary_tp=boundary_fp=boundary_fn=0
    for r,p in zip(rows,predictions):
        a={(e["start"],e["end"]) for e in r["entities"] if e["role"]=="REJECTED_LOCATION"}
        b={(e["start"],e["end"]) for e in p["rejected"]}
        tp+=len(a&b); fp+=len(b-a); fn+=len(a-b)
        x={(e["start"],e["end"]) for e in r["entities"]}
        y={(e["start"],e["end"]) for e in p["entities"]+p["rejected"]}
        boundary_tp+=len(x&y); boundary_fp+=len(y-x); boundary_fn+=len(x-y)
    m["full_exact"]=sum(set(r["tags"])==set(p["tags"]) and
        {(e["role"],e["start"],e["end"]) for e in r["entities"]}==
        {(e["role"],e["start"],e["end"]) for e in p["entities"]+p["rejected"]}
        for r,p in zip(rows,predictions))/max(1,len(rows))
    m["rejected_precision"]=tp/max(1,tp+fp)
    m["rejected_recall"]=tp/max(1,tp+fn)
    m["rejected_false_positives"]=fp
    m["boundary_f1"]=2*boundary_tp/max(1,2*boundary_tp+boundary_fp+boundary_fn)
    m["rejected_f1"]=2*tp/max(1,2*tp+fp+fn) if tp+fn else None
    m["rejected_support"]=tp+fn
    m["confirmation_rate"]=sum(p["requires_confirmation"] for p in predictions)/max(1,len(rows))
    return m

def predict(rows, tokenizer, length, runner, decoder="token"):
    predictions=[]
    for row in rows:
        enc=encode(row,tokenizer,length)
        start=time.perf_counter()
        # Skip trailing padding for v2; ONNX already has a dynamic sequence axis.
        end = int(enc["attention_mask"].sum()) if decoder == "word" else length
        token,tag,role=runner(enc["input_ids"][:end].unsqueeze(0),enc["attention_mask"][:end].unsqueeze(0))
        pred=decode(row["text"],enc["offsets"][:end],token[0],tag[0],role[0])
        pred["elapsed_ms"]=round((time.perf_counter()-start)*1000,2)
        predictions.append(pred)
    return predictions

def torch_runner(model):
    model.eval()
    def run(ids,mask):
        with torch.inference_mode():
            tok,tag,role=model(ids,mask)
        return tok.numpy(),tag.numpy(),role.numpy()
    return run

def read_rows(args):
    validate(ROOT/"schema_v3.json",args.dataset)
    return [json.loads(l) for l in args.dataset.read_text(encoding="utf-8").splitlines()]

def load_model(out, checkpoint="best"):
    meta=json.loads((out/"metadata.json").read_text(encoding="utf-8"))
    if meta["bio"] != BIO or meta["tags"] != TAGS or meta.get("roles") != ROLES:
        raise ValueError("Checkpoint schema differs from current code")
    tokenizer=AutoTokenizer.from_pretrained(out/"tokenizer",use_fast=True,local_files_only=True)
    model=MotoNLU(AutoModel.from_config(AutoConfig.from_pretrained(out/"encoder_config",local_files_only=True),
                                        attn_implementation="eager"))
    state=torch.load(out/("last.pt" if checkpoint=="last" else "best.pt"),map_location="cpu",weights_only=True)
    if checkpoint=="last": state=state["model"]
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
              dataset_sha256=digest(args.dataset),decoder=args.decoder,roles=ROLES,experiment="v5.1",init_sha256=digest(args.init/"best.pt"))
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
        model,tokenizer,source=load_model(args.init)
        if source.get("experiment")!="v4" or source["length"]!=args.length:
            raise ValueError("Expected compatible v4 checkpoint")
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
        {"params":list(model.token_head.parameters())+list(model.tag_head.parameters())+list(model.role_head.parameters()),"lr":args.lr}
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
    role_counts=torch.bincount(torch.cat([r["role_labels"][r["role_labels"]>=0] for r in encoded]),minlength=len(ROLES)).float()
    role_weights=(role_counts.sum()/role_counts.clamp(min=1)/len(ROLES)).sqrt().clamp(.5,2)
    print("Role weights:",dict(zip(ROLES,role_weights.tolist())),flush=True)
    loss_role=nn.CrossEntropyLoss(ignore_index=-100,weight=role_weights,reduction="sum")
    first=1
    best=(-1.,-1.)
    if args.resume:
        state=torch.load(checkpoint,map_location="cpu",weights_only=True)
        model.load_state_dict(state["model"])
        optimizer.load_state_dict(state["optimizer"])
        first=state["epoch"]+1
        best=tuple(state["best"])
    print(f"Train={len(train_rows)} validation={len(val_rows)}; trainable={sum(p.numel() for p in model.parameters() if p.requires_grad):,}",flush=True)
    if not args.resume:
        score=metrics(val_rows,predict(val_rows,tokenizer,args.length,torch_runner(model),args.decoder))
        best=(score["full_exact"],(score["span_f1"]+score["tag_f1"]+(score["rejected_f1"] or 0))/3)
        atomic_save(model.state_dict(),out/"best.pt")
        write_json(out/"best_validation.json",score)
        print(json.dumps({"epoch":0,"validation":score,"best":best}),flush=True)
    for epoch in range(first,args.epochs+1):
        seed(args.seed+epoch)
        loader=DataLoader(encoded,batch_size=args.batch,shuffle=True,num_workers=0,
                          generator=torch.Generator().manual_seed(args.seed+epoch))
        model.train()
        running=0.
        for step,batch in enumerate(loader,1):
            optimizer.zero_grad(set_to_none=True)
            end = int(batch["attention_mask"].sum(dim=1).max()) if args.decoder == "word" else args.length
            token,tag,role=model(batch["input_ids"][:,:end],batch["attention_mask"][:,:end])
            loss=loss_token(token.reshape(-1,len(BIO)),batch["token_labels"][:,:end].reshape(-1))+loss_tag(tag,batch["tag_labels"])
            targets=batch["role_labels"][:,:end].reshape(-1)
            denom=role_weights[targets[targets>=0]].sum().clamp(min=1)
            loss=loss+loss_role(role.reshape(-1,len(ROLES)),targets)/denom
            loss.backward()
            nn.utils.clip_grad_norm_(model.parameters(),1.)
            optimizer.step()
            running+=loss.item()
            if step%10==0 or step==len(loader):
                print(f"epoch {epoch}/{args.epochs} batch {step}/{len(loader)} loss={running/step:.4f}",flush=True)
        predictions=predict(val_rows,tokenizer,args.length,torch_runner(model),args.decoder)
        score=metrics(val_rows,predictions)
        rank=(score["full_exact"],(score["span_f1"]+score["tag_f1"]+(score["rejected_f1"] or 0))/3)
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
    model,tokenizer,meta=load_model(args.out,args.checkpoint)
    splits=["validation","regression"] if args.regression else ["validation"]
    if args.blind:
        rows=[json.loads(l) for l in args.blind.read_text(encoding="utf-8").splitlines()]
        splits=["validation"]
    report_dir = args.report_dir or args.out
    report_dir.mkdir(parents=True,exist_ok=True)
    for split in splits:
        subset=[r for r in rows if r["split"]==split]
        predictions=predict(subset,tokenizer,meta["length"],torch_runner(model),meta.get("decoder","token"))
        report=metrics(subset,predictions)
        write_json(report_dir/f"{split}_report.json",{"metrics":report,"cases":[{"expected":r,"predicted":p} for r,p in zip(subset,predictions)]})
        print(split,json.dumps(report),flush=True)
        for r,p in zip(subset,predictions):
            if split=="regression" or set(r["tags"])!=set(p["tags"]) or sorted(r["entities"],key=lambda e:e["start"])!=sorted(p["entities"]+p["rejected"],key=lambda e:e["start"]):
                print(r["text"],"\n expected:",r["tags"],r["entities"],"\n predicted:",p["tags"],p["entities"],"\n rejected:",p["rejected"],"\n issues:",p["issues"],"\n confidence:",p["mode_confidence"],flush=True)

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
                      output_names=["token_logits","tag_logits","role_logits"],opset_version=17,
                      dynamo=False,dynamic_axes={"input_ids":{0:"batch",1:"sequence"},
                      "attention_mask":{0:"batch",1:"sequence"},
                      "token_logits":{0:"batch",1:"sequence"},"tag_logits":{0:"batch"},"role_logits":{0:"batch",1:"sequence"}})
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
        return sum(x["tags"]==y["tags"] and x["entities"]==y["entities"] and x["rejected"]==y["rejected"] and x["issues"]==y["issues"] for x,y in zip(a,b))/len(a)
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
    parser.add_argument("--epochs",type=int,default=2)
    parser.add_argument("--init",type=Path,default=Path.home()/"motogps-build/MotoNLU/v4")
    parser.add_argument("--freeze",type=int,default=3)
    parser.add_argument("--lr",type=float,default=5e-6)
    parser.add_argument("--resume",action="store_true")
    parser.add_argument("--decoder",choices=["word"],default="word",help="Saved in training metadata; evaluation/export use checkpoint setting")
    parser.add_argument("--report-dir",type=Path,help="Keep comparative evaluation reports separate")
    parser.add_argument("--checkpoint",choices=["best","last"],default="best",help="Evaluation only; never overwrites checkpoints")
    parser.add_argument("--blind",type=Path,help="Separate manually authored evaluation only")
    parser.add_argument("--regression",action="store_true",help="Report held-out real cases; do not tune on them")
    args=parser.parse_args()
    if min(args.threads,args.batch,args.epochs,args.length)<1:
        parser.error("positive threads, batch, epochs and length required")
    torch.set_num_threads(args.threads)
    {"train":train,"evaluate":evaluate,"export":export}[args.command](args)

if __name__=="__main__":
    main()
