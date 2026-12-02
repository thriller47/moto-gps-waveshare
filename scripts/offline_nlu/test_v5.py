import json,sys
from pathlib import Path
from collections import Counter
from validate_dataset import validate
ROOT=Path(__file__).resolve().parent
p=Path(sys.argv[1])
validate(ROOT/"schema_v3.json",p)
rows=[json.loads(l) for l in p.read_text().splitlines()]
assert Counter(r["split"] for r in rows)=={"train":6260,"validation":400,"regression":5}
blind=[json.loads(l) for l in (ROOT/"blind_v5.jsonl").read_text().splitlines()]
norm=lambda t:" ".join(t.casefold().split())
assert not ({norm(r["text"]) for r in rows}&{norm(r["text"]) for r in blind})
for r in blind:
    for e in r["entities"]: assert r["text"][e["start"]:e["end"]]==e["text"]
print("V5 corpus counts and evaluation isolation OK")
