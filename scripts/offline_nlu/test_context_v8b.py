#!/usr/bin/env python3
import hashlib
import unittest
from collections import Counter
import generate_dataset_v8b as b
from evaluate_context_v8b import guarded, diagnostics

class CorpusTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.rows = b.build()

    def test_counts(self):
        self.assertEqual(Counter(r["split"] for r in self.rows), {
            "train": 4650, "validation": 483, "blind": 483,
            "v8a_validation": 483, "heldout": 483, "regression": 4})

    def test_contrasts(self):
        groups = {}
        for r in self.rows:
            if r["family"].startswith("v8b/train/contrast/"):
                groups.setdefault(r["family"], []).append(r)
        self.assertEqual(len(groups), sum(x[-1] for x in b.PAIRS))
        for pair in groups.values():
            self.assertEqual(len(pair), 2)
            self.assertNotEqual(pair[0]["action"], pair[1]["action"])

    def test_determinism(self):
        self.assertEqual(hashlib.sha256(b.canonical(self.rows)).digest(),
                         hashlib.sha256(b.canonical(b.build())).digest())

    def test_stt(self):
        text = "Tra -5 minuti, 3,5 km e 2.5 km."
        lo = text.index("3,5")
        clean, entities = b.stt(text, [dict(role="STOP_DISTANCE", start=lo, end=lo+6, text=text[lo:lo+6])])
        self.assertEqual(clean, "tra -5 minuti 3,5 km e 2.5 km")
        self.assertEqual(entities[0]["text"], "3,5 km")

class GuardTest(unittest.TestCase):
    def test_extra_place(self):
        row = dict(id="x", text="ora Alba", action="REPLACE_DESTINATION",
                   entities=[dict(role="PLACE", start=4,end=8,text="Alba")])
        p = dict(action="REPLACE_DESTINATION",confidence=.96,entities=[
            dict(role="PLACE",start=0,end=3,text="ora"), *row["entities"]])
        self.assertEqual(guarded(row,p)[1], "place_cardinality")
        filtered,_,report = diagnostics([row],[p])
        self.assertEqual(filtered[0]["action"], "REJECT")
        self.assertEqual(report["raw_thresholds"][0]["accepted_wrong"], 1)
        self.assertEqual(report["guarded_thresholds"][0]["accepted"], 0)

    def test_reject_spans_cleared(self):
        row = dict(text="Alba",action="REJECT",entities=[])
        p = dict(action="REJECT",confidence=.99,entities=[dict(role="PLACE",start=0,end=4,text="Alba")])
        self.assertEqual(guarded(row,p)[0]["entities"], [])

    def test_valid(self):
        row = dict(text="Ora",action="ADD_PLACE",entities=[dict(role="PLACE",start=0,end=3,text="Ora")])
        p = dict(action="ADD_PLACE",confidence=.99,entities=row["entities"])
        self.assertEqual(guarded(row,p),(p,None))

if __name__ == "__main__":
    unittest.main()
