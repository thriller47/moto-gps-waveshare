#!/usr/bin/env python3
import unittest
from collections import Counter
import random
import numpy as np
import generate_dataset_v8c as c
from evaluate_context_v8c import decode, reason, candidate, project, joint, choose_threshold

def pred(text,action,spans,confidence=.99):
    return dict(action=action,confidence=confidence,entities=[
        dict(role=role,start=text.index(value),end=text.index(value)+len(value),text=value,confidence=.92)
        for role,value in spans])

class CorpusTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.rows=c.build()
    def test_counts(self):
        self.assertEqual(Counter(r["split"] for r in self.rows),dict(train=7000,validation=483,blind=483,
            v8a_validation=483,heldout=483,v8b_validation=483,v8b_blind=483,regression=4))
        self.assertEqual(len(self.rows),9902)
    def test_previous_place(self):
        for template in ("Da {Q} cambia meta in {P}","Arriva a {P} invece di {Q}"):
            t,e=c.render(template,random.Random(8),"REPLACE_DESTINATION","train")
            self.assertEqual({x["role"] for x in e},{"PLACE","PREVIOUS_PLACE"})
            self.assertNotEqual(e[0]["text"],e[1]["text"])
            self.assertTrue(all(t[x["start"]:x["end"]]==x["text"] for x in e))
    def test_determinism(self):
        self.assertEqual(c.b.canonical(self.rows),c.b.canonical(c.build()))
    def test_pairs(self):
        groups=Counter(r["family"] for r in self.rows if r["family"].startswith("v8c/train/contrast/"))
        self.assertEqual(len(groups),sum(p[-1] for p in c.PAIRS))
        self.assertEqual(set(groups.values()),{2})

class GuardTest(unittest.TestCase):
    def test_previous(self):
        text="Non Cuneo ma Bra"
        p=pred(text,"REPLACE_DESTINATION",[("PREVIOUS_PLACE","Cuneo"),("PLACE","Bra")])
        self.assertIsNone(reason(text,p))
        self.assertEqual([e["text"] for e in project(p)["entities"]],["Bra"])
        self.assertEqual(joint(p),.92)
    def test_duplicate(self):
        text="ora Alba"
        p=pred(text,"REPLACE_DESTINATION",[("PLACE","ora"),("PLACE","Alba")])
        self.assertEqual(reason(text,p),"duplicate_role")
    def test_numeric(self):
        for text,literal,expected in [("tra -8 minuti","8 minuti","negative_number"),
            ("tra −8 minuti","8 minuti","negative_number"),
            ("tra 3,5 km","5 km","unsupported_decimal"),
            ("tra 2.5 km","5 km","unsupported_decimal"),
            ("tra 0 minuti","0 minuti","nonpositive_number"),
            ("tra 999 minuti","999 minuti","number_outside_experimental_range"),
            ("tra 8 minuti","8 minuti",None)]:
            p=pred(text,"STOP_COFFEE",[("STOP_DISTANCE" if "km" in text else "STOP_TIME",literal)])
            self.assertEqual(reason(text,p),expected)
    def test_abstain_disagreement(self):
        text="ora Alba"; raw=pred(text,"REPLACE_DESTINATION",[("PLACE","ora"),("PLACE","Alba")])
        conditioned=pred(text,"REPLACE_DESTINATION",[("PLACE","Alba")])
        g,why=candidate(dict(text=text),raw,conditioned)
        self.assertEqual((g["action"],why),("REJECT","raw_conditioned_disagreement"))
    def test_keep(self):
        text="La tappa Alba deve restare nel giro"
        p=pred(text,"REMOVE_STOP",[("STOP_NAME","Alba")])
        self.assertEqual(candidate(dict(text=text),p,p)[1],"preserve_stop_confirmation")
    def test_multiple(self):
        text="Programma una fermata per carburante più una per pranzare a metà del tragitto"
        p=pred(text,"STOP_FOOD",[("STOP_HALF","a metà del tragitto")])
        self.assertEqual(candidate(dict(text=text),p,p)[1],"multiple_request_confirmation")
    def test_word_negative(self):
        text="tra meno cinque minuti"
        p=pred(text,"STOP_COFFEE",[("STOP_TIME","cinque minuti")])
        self.assertEqual(reason(text,p),"negative_word")
    def test_calibration(self):
        def row(t,r,c,f):
            return dict(threshold=t,risk=r,correct_valid_coverage=c,false_accept_reject=f)
        bad=[row(.85,.02,.95,0),row(.95,0.,.70,0),row(.90,.005,.90,1)]
        self.assertIsNone(choose_threshold(bad))
        self.assertEqual(choose_threshold(bad+[row(.92,.005,.88,0)])["threshold"],.92)
    def test_unmasked_confidence(self):
        text="Alba"; logits=np.zeros((1,len(c.BIO)))
        logits[0,c.BIO.index("B-STOP_NAME")]=9
        logits[0,c.BIO.index("B-PLACE")]=5
        raw=decode(text,[(0,4)],logits)
        masked=decode(text,[(0,4)],logits,"ADD_PLACE")
        self.assertEqual(raw[0]["role"],"STOP_NAME")
        self.assertEqual(masked[0]["role"],"PLACE")
        self.assertLess(masked[0]["confidence"],.1)
if __name__=="__main__": unittest.main()
