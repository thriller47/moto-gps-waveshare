"""V7 template and replay helper smoke tests, no model download."""
import json
import random
import tempfile
import unittest
from pathlib import Path
from collections import Counter
from generate_dataset_v7 import forms, sample_values, render, skeleton, round_robin, fill_balanced, QUOTAS, ROOT
from stt_normalize import normalize_row, normalized_key
from validate_dataset import validate

class V7Tests(unittest.TestCase):
    def test_every_form(self):
        rng=random.Random(4707)
        rows=[]
        for family,variants in forms().items():
            for i,(template,tags) in enumerate(variants):
                values,poi,tourist=sample_values(rng)
                tags=["POI_"+poi if t=="POI_X" else "TOURIST_"+tourist if t=="TOURIST_X" else t for t in tags]
                row=render(template,values,tags,f"{family}-{i}",f"test-{family}")
                rows.append(row)
                for e in row["entities"]:
                    self.assertEqual(row["text"][e["start"]:e["end"]],e["text"])
                n=normalize_row(row)
                self.assertEqual(n["text"],normalized_key(row["text"]))
                self.assertTrue(all(n["text"][e["start"]:e["end"]]==e["text"] for e in n["entities"]))
        self.assertEqual(set(forms()),set(QUOTAS))
        self.assertGreaterEqual(len(rows),100)
        # Shared validator requires all three splits; use synthetic test-only anchors.
        rows.extend([dict(id="validation-test",group="validation-test",split="validation",text="Solo un test di validazione.",tags=["NO_ACTION"],entities=[]),
                     dict(id="regression-test",group="regression-test",split="regression",text="Solo un test di regressione.",tags=["NO_ACTION"],entities=[])])
        with tempfile.TemporaryDirectory() as tmp:
            p=Path(tmp)/"test.jsonl"
            p.write_text("".join(json.dumps(r,ensure_ascii=False)+"\n" for r in rows),encoding="utf-8")
            self.assertEqual(validate(ROOT/"schema_v3.json",p)["train"],len(rows)-2)

    def test_saturated_template_does_not_block_family(self):
        capacities=[2,0,20]
        def add(idx):
            if capacities[idx]==0:
                return False
            capacities[idx]-=1
            return True
        counts,retired=fill_balanced(3,10,add,max_misses=3)
        self.assertEqual(dict(counts),{0:2,2:8})
        self.assertEqual(set(retired),{0,1})

    def test_all_templates_saturated(self):
        counts,retired=fill_balanced(2,10,lambda idx: False,max_misses=2)
        self.assertEqual(sum(counts.values()),0)
        self.assertEqual(set(retired),{0,1})

    def test_skeleton_and_balance(self):
        values,_,_=sample_values(random.Random(2))
        a=render("Portami a {D}.",values,["POINT_TO_POINT"],"a","test")
        values["D"]="Roma"
        b=render("Portami a {D}.",values,["POINT_TO_POINT"],"b","test")
        c=render("Vai verso {D}.",values,["POINT_TO_POINT"],"c","test")
        self.assertEqual(skeleton(a),skeleton(b))
        first=list(round_robin([a,b,c],random.Random(1)))[:2]
        self.assertEqual(len({skeleton(r) for r in first}),2)

if __name__=="__main__": unittest.main()
