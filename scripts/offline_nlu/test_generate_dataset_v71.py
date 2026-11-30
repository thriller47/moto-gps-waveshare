import json
import random
import tempfile
import unittest
from pathlib import Path
from generate_dataset_v71 import forms,candidate,choose_removals,ROOT,P
from stt_normalize import normalize_row,normalized_key
from validate_dataset import validate

class V71Tests(unittest.TestCase):
    def test_templates(self):
        rows=[]
        rng=random.Random(4771)
        for family,variants in forms().items():
            for i,(template,tags) in enumerate(variants):
                row=candidate(template,tags,rng,i)
                row.update(id=f"{family}-{i}",group=f"test-{family}")
                roles=[e["role"] for e in row["entities"]]
                self.assertEqual(roles.count("DESTINATION"),1)
                self.assertEqual(roles.count("STOP_LOCATION"),int("{S}" in template))
                self.assertEqual(len({e["text"] for e in row["entities"]}),len(roles))
                for e in normalize_row(row)["entities"]:
                    self.assertEqual(normalized_key(e["text"]),e["text"])
                rows.append(row)
        rows.extend([dict(id="val",group="val",split="validation",text="Solo un test.",tags=["NO_ACTION"],entities=[]),
                     dict(id="reg",group="reg",split="regression",text="Altro test.",tags=["NO_ACTION"],entities=[])])
        with tempfile.TemporaryDirectory() as tmp:
            p=Path(tmp)/"test.jsonl"
            p.write_text("".join(json.dumps(r,ensure_ascii=False)+"\n" for r in rows),encoding="utf-8")
            self.assertEqual(validate(ROOT/"schema_v3.json",p)["train"],54)
    def test_remove_repeated_before_unique_and_protect_user(self):
        def row(id,city,phrase):
            text=phrase+city
            return dict(id=id,group="v7-train-route",split="train",text=text,tags=P,format="natural",
                        entities=[dict(role="DESTINATION",start=len(phrase),end=len(text),text=city)])
        rows=[row("a","Alba","Vai a "),row("b","Bra","Vai a "),row("c","Cuneo","Vai a "),
              row("d","Roma","Raggiungi "),row("e","Asti","Vai a ")]
        removed=choose_removals(rows,"route",2,{normalized_key(rows[-1]["text"])},random.Random(1))
        self.assertTrue({r["id"] for r in removed}<={"a","b","c"})
if __name__=="__main__": unittest.main()
