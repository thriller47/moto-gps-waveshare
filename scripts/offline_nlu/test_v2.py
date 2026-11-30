#!/usr/bin/env python3
"""Decoder and committed v2 corpus tests; no model download."""
import collections
import json
import unittest
from pathlib import Path
import numpy as np
from word_decoder import decode_words
from validate_dataset import validate

ROOT = Path(__file__).resolve().parent
BIO = ["O","B-DESTINATION","I-DESTINATION","B-WAYPOINT","I-WAYPOINT",
       "B-STOP_LOCATION","I-STOP_LOCATION","B-DURATION","I-DURATION"]

class WordDecoderTest(unittest.TestCase):
    def test_fragmented_word_cannot_split(self):
        text = "Cortina d'Ampezzo"
        offsets = [(0,0),(0,7),(8,9),(9,10),(10,13),(13,17),(0,0)]
        logits = np.full((len(offsets),len(BIO)),-2.)
        logits[:,0] = -1.
        logits[1,1] = 8.
        logits[2,2] = 9.
        logits[3,2] = 9.
        logits[4,3] = 10. # deliberately conflicting subword
        logits[4,2] = 8.
        logits[5,4] = 10.
        logits[5,2] = 8.
        self.assertEqual(decode_words(text,offsets,logits,BIO),
                         [{"role":"DESTINATION","start":0,"end":17,"text":text}])

    def test_distinct_waypoints_not_merged(self):
        text = "Alba e Bra"
        offsets = [(0,4),(5,6),(7,10)]
        logits = np.full((3,len(BIO)),-5.)
        logits[0,3]=8.; logits[1,0]=8.; logits[2,3]=8.
        self.assertEqual([x["text"] for x in decode_words(text,offsets,logits,BIO)],["Alba","Bra"])

    def test_empty(self):
        self.assertEqual(decode_words("",[(0,0)],np.zeros((1,len(BIO))),BIO),[])

class DatasetV2Test(unittest.TestCase):
    def test_counts_and_held_out_examples(self):
        path=ROOT/"dataset_v2.jsonl"
        self.assertEqual(validate(ROOT/"schema.json",path),
                         {"train":2400,"validation":595,"regression":5})
        rows=[json.loads(l) for l in path.read_text(encoding="utf-8").splitlines()]
        seed=[json.loads(l) for l in (ROOT/"seed.jsonl").read_text(encoding="utf-8").splitlines()]
        self.assertEqual([r for r in rows if r["split"]=="regression"],
                         [r for r in seed if r["split"]=="regression"])
        for split,n in [("train",195),("validation",33)]:
            counts=collections.Counter(e["role"] for r in rows if r["split"]==split for e in r["entities"])
            self.assertEqual(counts["STOP_LOCATION"],n)

if __name__=="__main__":
    unittest.main()
