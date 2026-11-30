"""Paired raw/corrected evaluation of existing V6 checkpoints."""
import argparse
from collections import Counter
import json
from pathlib import Path
from types import SimpleNamespace
from postprocess_v6 import postprocess
from stt_normalize import normalize_row
from motonlu_v6 import ROOT,digest,load_model,metrics,predict,read_rows,torch,torch_runner,write_json

def exact(row,p):
    def spans(es):
        return {(e["role"],e["start"],e["end"]) for e in es}
    return set(row["tags"])==set(p["tags"]) and spans(row["entities"])==spans(p["entities"]+p["rejected"])

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--work",type=Path,required=True)
    parser.add_argument("--threads",type=int,default=6)
    parser.add_argument("--checkpoint",choices=["best"]+[f"epoch-{i}" for i in range(1,6)],default="best")
    parser.add_argument("--suite",choices=["all","historical","regression","stt","novel","blind"],default="all")
    parser.add_argument("--normalize-input",action="store_true")
    args=parser.parse_args()
    if args.threads<1: parser.error("threads must be positive")
    torch.set_num_threads(args.threads)
    dataset=args.work/"dataset.jsonl"
    rows=read_rows(SimpleNamespace(dataset=dataset))
    model,tokenizer,meta=load_model(args.work,args.checkpoint)
    if meta["dataset_sha256"]!=digest(dataset):
        raise ValueError("Dataset differs from training checkpoint")
    runner=torch_runner(model)
    checkpoint_hash=digest(args.work/(args.checkpoint+".pt"))
    output=args.work/"postprocess-v1"/args.checkpoint/("normalized" if args.normalize_input else "original")
    suite_files={"stt":args.work/"stt.jsonl","novel":args.work/"novel.jsonl","blind":ROOT/"blind_v5.jsonl"}
    suites=["historical","regression","stt","novel","blind"] if args.suite=="all" else [args.suite]
    for suite in suites:
        if suite in ("historical","regression"):
            split="validation" if suite=="historical" else "regression"
            subset=[r for r in rows if r["split"]==split]
        else:
            subset=[json.loads(line) for line in suite_files[suite].read_text(encoding="utf-8").splitlines()]
            subset=[r for r in subset if r["split"]=="validation"]
        if not subset: raise ValueError(f"Empty suite {suite}")
        if args.normalize_input:
            subset=[normalize_row(row) for row in subset]
        raw=predict(subset,tokenizer,meta["length"],runner,meta.get("decoder","token"))
        pairs=[postprocess(row["text"],p) for row,p in zip(subset,raw)]
        corrected=[p for p,_ in pairs]
        cases=[]
        changes=Counter()
        repaired=regressed=changed=0
        for row,original,(result,actions) in zip(subset,raw,pairs):
            before,after=exact(row,original),exact(row,result)
            repaired+=int(not before and after)
            regressed+=int(before and not after)
            changed+=bool(actions)
            changes.update(a["rule"] for a in actions)
            cases.append(dict(expected=row,raw=original,corrected=result,changes=actions,raw_exact=before,corrected_exact=after))
        report=dict(suite=suite,checkpoint=args.checkpoint,checkpoint_sha256=checkpoint_hash,
                    normalized_input=args.normalize_input,raw=metrics(subset,raw),corrected=metrics(subset,corrected),
                    changed_cases=changed,repaired=repaired,regressed=regressed,rule_counts=dict(changes))
        output.mkdir(parents=True,exist_ok=True)
        write_json(output/f"{suite}_report.json",dict(report,cases=cases))
        print(json.dumps(report,ensure_ascii=False),flush=True)
        for case in cases:
            if case["changes"]:
                print(json.dumps(case,ensure_ascii=False),flush=True)

if __name__=="__main__":
    main()
