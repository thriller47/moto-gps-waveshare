#!/usr/bin/env python3
"""Compare Android fixture logits/decoder against the same ONNX on desktop."""
import argparse
import json
from pathlib import Path
import numpy as np
import onnxruntime as ort
from motonlu_v6 import decode, digest

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("report",type=Path)
    p.add_argument("--work",type=Path,default=Path.home()/"motogps-build/MotoNLU/v72")
    args=p.parse_args()
    raw=args.report.read_bytes()
    report=json.loads(raw.decode("utf-16" if raw.startswith((b"\xff\xfe",b"\xfe\xff")) else "utf-8-sig"))
    model=args.work/"motonlu-int8.onnx"
    if digest(model)!=report["model_sha256"]: raise ValueError("ONNX hash differs")
    f=report["expected"]
    text=f["text"]
    def cp(i):
        return len(text.encode("utf-16-le")[:2*i].decode("utf-16-le"))
    offsets=[(cp(a),cp(b)) for a,b in f["offsets"]]
    ids=np.asarray([f["ids"]],dtype=np.int64)
    keys=["token_logits","tag_logits","role_logits"]
    android=[np.asarray(report[k],dtype=np.float32) for k in keys]
    opts=ort.SessionOptions()
    opts.intra_op_num_threads=2
    opts.inter_op_num_threads=1
    session=ort.InferenceSession(str(model),sess_options=opts,providers=["CPUExecutionProvider"])
    desktop=[x[0] for x in session.run(keys,{"input_ids":ids,"attention_mask":np.ones_like(ids)})]
    def compact(p):
        return dict(tags=p["tags"],spans=sorted(p["entities"]+p["rejected"],key=lambda e:e["start"]))
    expected=dict(tags=f["tags"],spans=sorted([dict(e,start=cp(e["start"]),end=cp(e["end"])) for e in f["entities"]+f["rejected"]],key=lambda e:e["start"]))
    actual=dict(tags=report["actual_tags"],spans=[dict(e,start=cp(e["start"]),end=cp(e["end"])) for e in report["actual_spans"]])
    from_android=compact(decode(text,offsets,*android))
    from_desktop=compact(decode(text,offsets,*desktop))
    def same(a,b):
        return set(a["tags"])==set(b["tags"]) and a["spans"]==b["spans"]
    print(json.dumps(dict(fixture_index=report["fixture_index"],text=text,
        android_ort=report["ort_version"],desktop_ort=ort.__version__,abi=report["abi"],
        expected=expected,android_kotlin=actual,android_logits_python=from_android,desktop_python=from_desktop,
        kotlin_matches_python_on_same_logits=same(actual,from_android),
        desktop_matches_fixture=same(from_desktop,expected),
        android_logits_match_fixture=same(from_android,expected),
        differences={k:dict(max_abs=float(np.max(np.abs(a-b))),mean_abs=float(np.mean(np.abs(a-b)))) for k,a,b in zip(keys,android,desktop)}),
        ensure_ascii=False,indent=2))
if __name__=="__main__": main()
