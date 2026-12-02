#!/usr/bin/env python3
"""Stage an experimental Android bundle outside packaged assets after export/parity gates."""
import argparse
import json
from pathlib import Path
import shutil
import tempfile

import onnxruntime as ort
from motonlu_v6 import ROOT, BIO, TAGS, ROLES, decode, digest, load_model, metrics, predict, torch_runner
from stt_normalize import normalize_row

CHECKPOINT="37cdd1b9d6d46f3cf67a28454f5cf05a8751d3747c665e7404d226ccaf920f73"

def read(path):
    return [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines()]

def write(path,obj):
    path.write_text(json.dumps(obj,ensure_ascii=False,indent=2)+"\n",encoding="utf-8")

def utf16(text,n):
    return len(text[:n].encode("utf-16-le"))//2

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--work",type=Path,required=True)
    p.add_argument("--assets",type=Path,required=True)
    p.add_argument("--threads",type=int,default=6)
    a=p.parse_args()
    w=a.work.resolve()
    if digest(w/"best.pt")!=CHECKPOINT:
        raise ValueError("Expected the examined V7.2 best.pt, not another checkpoint")
    report=json.loads((w/"export_report.json").read_text())
    model_file=w/"motonlu-int8.onnx"
    if (report.get("checkpoint_sha256")!=CHECKPOINT or
        report["sha256"]!=digest(model_file) or
        report["fp32_parity"]<.99 or report["int8_parity"]<.95):
        raise ValueError("Fresh V7.2 export with successful parity report required")
    model,tok,meta=load_model(w)
    if meta["experiment"]!="v7.2" or meta["decoder"]!="word" or meta["dataset_sha256"]!=digest(w/"dataset.jsonl"):
        raise ValueError("Source model metadata mismatch")
    tj=json.loads(tok.backend_tokenizer.to_str())
    norm=tj["normalizer"]
    wp=tj["model"]
    if (norm["type"]!="BertNormalizer" or tj["pre_tokenizer"]["type"]!="BertPreTokenizer" or
        wp["type"]!="WordPiece" or wp["continuing_subword_prefix"]!="##"):
        raise ValueError("Tokenizer pipeline not supported by Android pilot")
    if any(not t["special"] for t in tj.get("added_tokens",[])):
        raise ValueError("Non-special added tokens need an explicit tokenizer implementation")
    opts=ort.SessionOptions()
    opts.intra_op_num_threads=a.threads
    session=ort.InferenceSession(str(model_file),sess_options=opts,providers=["CPUExecutionProvider"])
    def run(ids,mask):
        return session.run(["token_logits","tag_logits","role_logits"],{"input_ids":ids.numpy(),"attention_mask":mask.numpy()})
    def same(x,y):
        return all(x[k]==y[k] for k in ("tags","entities","rejected","issues"))
    checks={}
    for name in ("stt","novel"):
        rows=[normalize_row(r) for r in read(w/(name+".jsonl"))]
        base=predict(rows,tok,meta["length"],torch_runner(model),"word")
        ints=predict(rows,tok,meta["length"],run,"word")
        parity=sum(same(x,y) for x,y in zip(base,ints))/len(rows)
        b,m=metrics(rows,base),metrics(rows,ints)
        checks[name]=dict(count=len(rows),parity=parity,pytorch_full_exact=b["full_exact"],int8_full_exact=m["full_exact"])
        if parity<.95 or m["full_exact"]<b["full_exact"]-.02:
            print(json.dumps(checks,indent=2),flush=True)
            raise RuntimeError("INT8 normalized-suite parity/accuracy gate failed")
    # Independent runtime contract: actual fast-tokenizer IDs and offsets,
    # and decoded INT8 outputs. No training or gold-based corrections.
    vals=[r for r in read(w/"dataset.jsonl") if r["split"]=="validation"]
    novel=read(w/"novel.jsonl")
    samples=[r["text"] for r in vals[::31]+novel[::37]]
    samples+=["Vai a L’Aquila, via Roma 8/A!", "Prima a Cuneo poi a Mondovì",
              "Un giro di un'ora e mezza", "A Sestrière, evita lo sterrato",
              "Non cercare bar, mi serve benzina", "Portami a Saint-Vincent"]
    fixtures=[]
    import numpy as np
    for original in samples:
        text=normalize_row({"text":original,"entities":[]})["text"]
        e=tok(text,return_offsets_mapping=True,truncation=False)
        if len(e["input_ids"])>meta["length"]: raise ValueError("Fixture exceeds model length")
        ids=np.asarray([e["input_ids"]],dtype=np.int64)
        mask=np.asarray([e["attention_mask"]],dtype=np.int64)
        token,tags,roles=session.run(["token_logits","tag_logits","role_logits"],{"input_ids":ids,"attention_mask":mask})
        pred=decode(text,e["offset_mapping"],token[0],tags[0],roles[0])
        def convert(spans):
            return [dict(s,start=utf16(text,s["start"]),end=utf16(text,s["end"])) for s in spans]
        fixtures.append(dict(original=original,text=text,ids=e["input_ids"],
            offsets=[[utf16(text,s),utf16(text,t)] for s,t in e["offset_mapping"]],
            tags=pred["tags"],entities=convert(pred["entities"]),rejected=convert(pred["rejected"])))
    target=a.assets.resolve()
    target.parent.mkdir(parents=True,exist_ok=True)
    with tempfile.TemporaryDirectory(dir=target.parent) as tmp:
        bundle=Path(tmp)/"motonlu";bundle.mkdir()
        shutil.copyfile(model_file,bundle/"model.onnx")
        write(bundle/"vocab.json",wp["vocab"])
        write(bundle/"fixtures.json",fixtures)
        manifest=dict(version=1,model="v7.2",checkpoint_sha256=CHECKPOINT,model_bytes=model_file.stat().st_size,
            model_sha256=digest(bundle/"model.onnx"),vocab_sha256=digest(bundle/"vocab.json"),
            fixtures_sha256=digest(bundle/"fixtures.json"),length=meta["length"],
            bio=BIO,tags=TAGS,roles=ROLES,normalizer=norm,max_input_chars_per_word=wp["max_input_chars_per_word"],
            unk_id=tok.unk_token_id,cls_id=tok.cls_token_id,sep_id=tok.sep_token_id,
            checks=checks,fixture_count=len(fixtures))
        write(bundle/"manifest.json",manifest)
        if target.exists():
            if not all((target/f.name).is_file() and digest(target/f.name)==digest(f) for f in bundle.iterdir()):
                raise ValueError(f"Different bundle already exists at {target}; move it out explicitly")
        else:
            bundle.replace(target)
    print(json.dumps(dict(android_assets=str(target),manifest=manifest),indent=2),flush=True)

if __name__=="__main__": main()
