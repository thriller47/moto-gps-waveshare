import json
import random
import tempfile
import unittest
from pathlib import Path
from generate_dataset_v73 import forms,candidate,eligible,choose_removals,ROOT,P,REPLACE
from stt_normalize import normalize_row,normalized_key
from validate_dataset import validate

class V73Tests(unittest.TestCase):
    def test_templates_and_schema(self):
        rows=[]
        rng=random.Random(4773)
        for family,variants in forms().items():
            for i,(template,tags) in enumerate(variants):
                for fmt in ("natural","stt"):
                    row=candidate(template,tags,rng,i)
                    row.update(id=f"{family}-{i}-{fmt}",group=f"test-{family}")
                    if fmt=="stt": row=normalize_row(row)
                    roles=[e["role"] for e in row["entities"]]
                    self.assertEqual(roles.count("DESTINATION"),int("POINT_TO_POINT" in row["tags"]))
                    self.assertEqual(roles.count("STOP_LOCATION"),int("{S}" in template))
                    self.assertEqual(roles.count("REJECTED_LOCATION"),int("{R}" in template or "{AR}" in template))
                    self.assertEqual(len({normalized_key(e["text"]) for e in row["entities"]}),len(roles))
                    self.assertFalse("MIDPOINT" in row["tags"] and "STOP_LOCATION" in roles)
                    if "SERVICE_ALONG_ROUTE" in row["tags"]:
                        self.assertTrue(any(t.startswith("POI_") for t in row["tags"]))
                    if "NO_ACTION" in row["tags"]:
                        self.assertEqual(row["tags"],["NO_ACTION"])
                        self.assertEqual(roles,[])
                    rows.append(row)
        rows.extend([dict(id="val",group="val",split="validation",text="Solo un test.",tags=["NO_ACTION"],entities=[]),
                     dict(id="reg",group="reg",split="regression",text="Altro test.",tags=["NO_ACTION"],entities=[])])
        with tempfile.TemporaryDirectory() as tmp:
            p=Path(tmp)/"test.jsonl"
            p.write_text("".join(json.dumps(r,ensure_ascii=False)+"\n" for r in rows),encoding="utf-8")
            self.assertEqual(validate(ROOT/"schema_v3.json",p)["train"],2*sum(map(len,forms().values())))
    def test_protect_prior_and_user(self):
        def row(id,city,origin):
            text="Vai a "+city
            return dict(id=id,group="v7-train-route",split="train",text=text,tags=P,format="natural",origin=origin,
                        entities=[dict(role="DESTINATION",start=6,end=len(text),text=city)])
        rows=[row("a","Alba","replay"),row("b","Bra","contrastive"),
              row("v71-train-0","Cuneo","v71-role-contrast"),row("v72-train-0","Asti","v72-semantic-contrast"),row("d","Roma","replay")]
        user_keys={normalized_key(rows[-1]["text"])}
        self.assertFalse(eligible(rows[2],"route",user_keys))
        self.assertFalse(eligible(rows[3],"route",user_keys))
        self.assertFalse(eligible(rows[4],"route",user_keys))
        self.assertEqual({r["id"] for r in choose_removals(rows,"route",2,user_keys,random.Random(1))},{"a","b"})
        self.assertEqual(sum(REPLACE.values()),300)
if __name__=="__main__": unittest.main()
