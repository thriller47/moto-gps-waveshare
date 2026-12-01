#!/usr/bin/env python3
"""Reuse V6.1 optimizer mechanics on the separately generated V7.3 corpus."""
import argparse
import json
import math
from pathlib import Path
from motonlu_v61 import train, torch, digest
from generate_dataset_v73 import build

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("command",choices=["generate","train","refine"])
    p.add_argument("--source",type=Path,required=True)
    p.add_argument("--out",type=Path,required=True)
    p.add_argument("--threads",type=int,default=6)
    p.add_argument("--seed",type=int,default=47)
    p.add_argument("--length",type=int,default=128)
    p.add_argument("--batch",type=int,default=8)
    p.add_argument("--epochs",type=int)
    p.add_argument("--freeze",type=int,default=3)
    p.add_argument("--lr",type=float)
    p.add_argument("--accumulation",type=int,default=2)
    p.add_argument("--warmup-ratio",type=float,default=.1)
    p.add_argument("--resume",action="store_true")
    p.add_argument("--decoder",choices=["word"],default="word")
    args=p.parse_args()
    refine=args.command=="refine"
    if args.epochs is None: args.epochs=1 if refine else 5
    if args.lr is None: args.lr=5e-6 if refine else 2e-5
    args.init_from=args.source if refine else None
    if min(args.threads,args.batch,args.epochs,args.length,args.accumulation)<1 or not 0<=args.warmup_ratio<1 or not math.isfinite(args.lr) or args.lr<=0:
        p.error("Invalid training parameters")
    args.experiment="v7.3-refine" if refine else "v7.3"
    args.dataset=args.out/"dataset.jsonl"
    if args.command=="generate" or not args.dataset.exists():
        if args.resume: raise ValueError("Resume requires an existing V7.3 corpus")
        build(args.source,args.out)
    audit=json.loads((args.out/"corpus_audit.json").read_text(encoding="utf-8"))
    if audit["dataset_sha256"]!=digest(args.dataset) or audit["train"]!=8000 or audit.get("protected_prior")!=1120:
        raise ValueError("V7.3 corpus audit mismatch")
    if args.command in ("train","refine"):
        torch.set_num_threads(args.threads)
        train(args)
if __name__=="__main__": main()
