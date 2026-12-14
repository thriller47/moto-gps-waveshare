#!/usr/bin/env python3
"""Experimental FP32 ONNX export; compare with PyTorch, never stage to Android."""
import argparse
import hashlib
import json
from pathlib import Path
import shutil
import tempfile
import numpy as np
import torch
from motonlu_v8e import restore, rows_from, encode, digest, ACTIONS, BIO
from evaluate_context_v8e1 import decode, candidate, joint_pair, keys
from replay_context_v8e1 import CHECKPOINT, DATASET, THRESHOLD

def prediction(text,offsets,a,t):
    logits=np.asarray(a,dtype=np.float64)
    p=np.exp(logits-logits.max()); p/=p.sum()
    i=int(p.argmax()); act=ACTIONS[i]
    raw=dict(action=act,confidence=float(p[i]),entities=decode(text,offsets,t))
    cond=dict(action=act,confidence=float(p[i]),entities=decode(text,offsets,t,act))
    g,why=candidate(dict(text=text),raw,cond)
    return dict(raw=raw,conditioned=cond,guarded=g,reason=why,joint=joint_pair(raw,cond))

def signature(p):
    return tuple((p[k]["action"],sorted(keys(p[k]))) for k in ("raw","conditioned","guarded"))+(p["reason"],p["guarded"].get("stop_index"))

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out",type=Path,required=True)
    args=parser.parse_args()
    try:
        import onnx
        import onnxruntime as ort
    except ImportError as exc:
        raise SystemExit("Install compatible onnx and onnxruntime in the existing NLU venv before export") from exc
    out=args.out.resolve()
    meta=json.loads((out/"metadata.json").read_text(encoding="utf-8"))
    checkpoint_sha=digest(out/"best.pt")
    if meta["experiment"]!="v8e-contextual" or meta["dataset_sha256"]!=digest(out/"dataset.jsonl") or meta["actions"]!=ACTIONS or meta["bio"]!=BIO:
        raise ValueError("Expected intact V8e run")
    rows=rows_from(out)
    calibration=json.loads((out/"calibration.json").read_text(encoding="utf-8"))
    if calibration.get("split")!="validation" or calibration.get("score")!="joint" or calibration["checkpoint_sha256"]!=checkpoint_sha:
        raise ValueError("Evaluation/checkpoint mismatch")
    threshold=None if calibration["selected"] is None else calibration["selected"]["threshold"]
    if checkpoint_sha!=CHECKPOINT or meta["dataset_sha256"]!=DATASET or threshold!=THRESHOLD:
        raise ValueError("Expected frozen V8e.1 checkpoint and threshold")
    destination=out/"onnx-experimental-v8e1"
    if destination.exists(): raise ValueError("Export already exists; preserve or remove it explicitly")
    model,tok=restore(out)
    model.load_state_dict(torch.load(out/"best.pt",map_location="cpu",weights_only=True))
    model.eval()
    torch.set_num_threads(4)
    eval_rows=[r for r in rows if r["split"] in ("validation","blind","manual","v8d_manual","regression")]
    example=encode(eval_rows[0],tok,meta["length"])
    length=int(example["attention_mask"].sum())
    inputs=tuple(example[k][:length].unsqueeze(0) for k in ("input_ids","attention_mask"))
    with tempfile.TemporaryDirectory(prefix="onnx-v8e1-",dir=out) as tmp:
        stage=Path(tmp)/"bundle"; stage.mkdir()
        target=stage/"contextual-fp32.onnx"
        torch.onnx.export(model,inputs,str(target),input_names=["input_ids","attention_mask"],
            output_names=["action_logits","token_logits"],opset_version=17,dynamo=False,
            dynamic_axes={"input_ids":{0:"batch",1:"sequence"},"attention_mask":{0:"batch",1:"sequence"},
            "action_logits":{0:"batch"},"token_logits":{0:"batch",1:"sequence"}})
        onnx.checker.check_model(str(target))
        session=ort.InferenceSession(str(target),providers=["CPUExecutionProvider"])
        mismatches=[]; max_action=max_token=max_joint=0.; cases=0
        # Both short dynamic batches and full padded batches; check every new-suite row once.
        with torch.inference_mode():
            for begin in range(0,len(eval_rows),8):
                group=eval_rows[begin:begin+8]
                enc=[encode(r,tok,meta["length"]) for r in group]
                end=meta["length"] if begin%16==0 else max(int(e["attention_mask"].sum()) for e in enc)
                ids,mask=[torch.stack([e[k][:end] for e in enc]) for k in ("input_ids","attention_mask")]
                pa,pt=[x.cpu().numpy() for x in model(ids,mask)]
                oa,ot=session.run(None,{"input_ids":ids.numpy(),"attention_mask":mask.numpy()})
                max_action=max(max_action,float(np.max(np.abs(pa-oa))))
                max_token=max(max_token,float(np.max(np.abs(pt-ot))))
                if not (np.allclose(pa,oa,rtol=1e-4,atol=2e-4) and np.allclose(pt,ot,rtol=1e-4,atol=2e-4)):
                    mismatches.append(dict(id=group[0]["id"],reason="logits_not_close"))
                for i,(row,e) in enumerate(zip(group,enc)):
                    args0=(row["text"],e["offsets"][:end])
                    p,q=prediction(*args0,pa[i],pt[i]),prediction(*args0,oa[i],ot[i])
                    max_joint=max(max_joint,abs(p["joint"]-q["joint"]))
                    if signature(p)!=signature(q):
                        mismatches.append(dict(id=row["id"],reason="decoded_prediction"))
                    if threshold is not None:
                        accept=lambda x:x["guarded"]["action"]!="REJECT" and x["joint"]>=threshold
                        if accept(p)!=accept(q):
                            mismatches.append(dict(id=row["id"],reason="threshold_decision"))
                    cases+=1
            # Explicit batch=1 smoke test at a different sequence length.
            r=eval_rows[-1]; e=encode(r,tok,meta["length"]); n=int(e["attention_mask"].sum())
            ids,mask=[e[k][:n].unsqueeze(0) for k in ("input_ids","attention_mask")]
            pa,pt=[x.cpu().numpy() for x in model(ids,mask)]
            oa,ot=session.run(None,{"input_ids":ids.numpy(),"attention_mask":mask.numpy()})
            if not (np.allclose(pa,oa,rtol=1e-4,atol=2e-4) and np.allclose(pt,ot,rtol=1e-4,atol=2e-4)):
                mismatches.append(dict(id=r["id"],reason="batch1_logits_not_close"))
        report=dict(policy="v8e.1",checkpoint_sha256=checkpoint_sha,cases=cases,threshold=threshold,
            max_action_logit_abs_diff=max_action,max_token_logit_abs_diff=max_token,
            max_joint_abs_diff=max_joint,mismatch_count=len(mismatches),mismatches=mismatches,
            opset=17,precision="fp32",provider="CPUExecutionProvider",
            caveat="Desktop PyTorch/ORT parity only; no Android latency or semantic deployment approval.")
        (out/"onnx_v8e1_parity_report.json").write_text(json.dumps(report,indent=2)+"\n")
        if mismatches: raise RuntimeError("ONNX parity failed; no bundle published")
        shutil.copytree(out/"tokenizer",stage/"tokenizer")
        for name in ("metadata.json","calibration.json"):
            shutil.copy2(out/name,stage/name)
        manifest=dict(experiment=meta["experiment"],policy="v8e.1",model_file=target.name,model_sha256=digest(target),
            actions=ACTIONS,bio=BIO,max_length=meta["length"],checkpoint_sha256=checkpoint_sha,
            inputs=["input_ids","attention_mask"],outputs=["action_logits","token_logits"],
            experimental=True,android_ready=False,parity=report)
        (stage/"manifest.json").write_text(json.dumps(manifest,indent=2)+"\n")
        stage.rename(destination)
    print(json.dumps(report,indent=2))
if __name__=="__main__": main()
