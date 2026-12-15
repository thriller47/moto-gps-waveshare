#!/usr/bin/env python3
"""Read-only audit of frozen V7.2/V8e corpora; no labels are inferred."""
import argparse
from collections import Counter, defaultdict
import hashlib
import json
from pathlib import Path
import unicodedata

V72_SHA = "22c29da04f3731f2c3d4f8ee3060bdd041aced836735833f681ab089909a2377"
V8E_SHA = "5deb01c71bc6f85dc9911ca762513bd6d628e352c77b13fc57c8ece0b1e4148e"


def key(text):
    # Conservative collision screen only, never a label or tokenizer transform.
    return " ".join("".join(" " if unicodedata.category(c).startswith("P") else c
                            for c in unicodedata.normalize("NFKC", text).casefold()).split())


def record(row, source, split=None):
    text = row["text"]
    previous = 0
    for e in sorted(row["entities"], key=lambda x: x["start"]):
        a, b = e["start"], e["end"]
        if not (previous <= a < b <= len(text) and text[a:b] == e["text"]):
            raise ValueError(f"Invalid span: {source}/{row['id']}")
        previous = b
    positive = "NO_ACTION" not in row["tags"] if "tags" in row else row["action"] != "REJECT"
    return dict(source=source, split=split or row["split"], id=row["id"], text=text,
                positive=positive, labels=row.get("tags", row.get("action")), entities=row["entities"])


def read(path, source, split=None, expected=None, held_only=False):
    data = path.read_bytes()
    if expected and hashlib.sha256(data).hexdigest() != expected:
        raise ValueError(f"Frozen corpus hash mismatch: {path}")
    rows = [json.loads(line) for line in data.decode("utf-8").splitlines() if line.strip()]
    return [record(r, source, split) for r in rows if not held_only or r["split"] != "train"]


def audit(rows):
    train, held = defaultdict(list), defaultdict(list)
    counts = Counter()
    for r in rows:
        k = key(r["text"])
        if not k:
            raise ValueError("Empty normalized utterance")
        (train if r["split"] == "train" else held)[k].append(r)
        counts[r["source"], r["split"], "positive" if r["positive"] else "negative"] += 1
    leakage = [dict(key=k, train=train[k], heldout=held[k]) for k in sorted(train.keys() & held.keys())]
    conflicts = []
    for k, group in sorted(train.items()):
        if len(group) < 2:
            continue
        cross = len({r["source"] for r in group}) > 1
        kinds = {r["positive"] for r in group}
        reason = ("cross_positive_negative" if cross and len(kinds) > 1 else
                  "cross_positive" if cross and True in kinds else
                  "cross_negative" if cross else "within_source_duplicate")
        conflicts.append(dict(key=k, reason=reason, rows=group))
    quarantine = {x["key"] for x in leakage + conflicts}
    candidates = Counter((r["source"], "positive" if r["positive"] else "negative_needs_review")
                         for k, group in train.items() if k not in quarantine for r in group)
    return dict(counts=[dict(source=s, split=t, label=l, count=n) for (s,t,l),n in sorted(counts.items())],
                leakage_keys=len(leakage), collision_keys=len(conflicts),
                conflict_types=dict(Counter(x["reason"] for x in conflicts)),
                quarantined_train_rows=sum(len(train[k]) for k in quarantine),
                candidates=[dict(source=s, label=l, count=n) for (s,l),n in sorted(candidates.items())],
                leakage=leakage, conflicts=conflicts,
                caveat="Exact conservative normalized collision screen only; no labels merged, no training set emitted, negatives are domain-specific, paraphrase leakage not excluded.")


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--v72", type=Path, required=True)
    p.add_argument("--v8e", type=Path, required=True)
    p.add_argument("--out", type=Path, required=True)
    args = p.parse_args()
    a = read(args.v72 / "dataset.jsonl", "v72", expected=V72_SHA)
    b = read(args.v8e / "dataset.jsonl", "v8e", expected=V8E_SHA)
    if Counter(r["split"] for r in a) != {"train":8000,"validation":400,"regression":5}:
        raise ValueError("Unexpected V7.2 split counts")
    if sum(r["split"] == "train" for r in b) != 10000 or len(b) != 15094:
        raise ValueError("Unexpected V8e split counts")
    extras = read(args.v72 / "novel.jsonl", "v72", "novel") + read(args.v72 / "stt.jsonl", "v72", "stt")
    if Counter(r["split"] for r in extras) != {"novel":450,"stt":400}:
        raise ValueError("Unexpected V7.2 extra suite counts")
    report = audit(a + b + extras)
    report["source_sha256"] = {"v72":V72_SHA,"v8e":V8E_SHA}
    args.out.mkdir(parents=True, exist_ok=True)
    target = args.out / "corpus_audit.json"
    payload = json.dumps(report, ensure_ascii=False, indent=2) + "\n"
    if target.exists() and target.read_text(encoding="utf-8") != payload:
        raise ValueError("Refusing to overwrite a different audit")
    target.write_text(payload, encoding="utf-8")
    print(json.dumps({k:v for k,v in report.items() if k not in ("leakage","conflicts")}, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
