#!/usr/bin/env python3
import unittest
from collections import Counter
import generate_dataset_v8d as d
from evaluate_context_v8d import candidate,reason,semantic_confirmation

def pred(text,action,role=None,value=None):
    return dict(action=action,confidence=.99,entities=[] if role is None else [
        dict(role=role,start=text.index(value),end=text.index(value)+len(value),text=value,confidence=.95)])

class CorpusTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.rows=d.build()
    def test_counts(self):
        self.assertEqual(Counter(r["split"] for r in self.rows),dict(train=9000,validation=483,blind=483,
            v8a_validation=483,heldout=483,v8b_validation=483,v8b_blind=483,v8c_validation=483,v8c_blind=483,regression=4,manual=60))
        self.assertEqual(len(self.rows),12928)
    def test_determinism(self):
        self.assertEqual(d.b.canonical(self.rows),d.b.canonical(d.build()))
    def test_pairs(self):
        groups=Counter(r["family"] for r in self.rows if r["family"].startswith("v8d/train/contrast/"))
        self.assertEqual(len(groups),sum(p[-1] for p in d.PAIRS))
        self.assertEqual(set(groups.values()),{2})
    def test_manual(self):
        self.assertEqual(set(r["action"] for r in d.manual_rows()),set(d.ACTIONS))

class GuardTest(unittest.TestCase):
    def assert_abstain(self,text,action,role,value,expected):
        p=pred(text,action,role,value)
        g,why=candidate(dict(text=text),p,p)
        self.assertEqual((g["action"],why),("REJECT",expected))
    def test_keep(self):
        self.assert_abstain("La tappa 8 rimane nella posizione attuale","MOVE_DOWN","STOP_NUMBER","8","preserve_stop_confirmation")
        self.assert_abstain("La fermata prima deve continuare a essere una tappa","MOVE_UP","STOP_NUMBER","prima","preserve_stop_confirmation")
        self.assertIsNone(semantic_confirmation("La fermata 8 deve scendere di un posto","MOVE_DOWN"))
        self.assertIsNone(semantic_confirmation("La fermata 8 non deve restare in programma","REMOVE_STOP"))
        self.assertIsNone(semantic_confirmation("Salta la prima fermata che resta da fare","REMOVE_NEXT"))
    def test_direction(self):
        self.assert_abstain("Fai salire di un posto la tappa 25","MOVE_DOWN","STOP_NUMBER","25","move_direction_disagreement")
        self.assert_abstain("Fai scendere di un posto la tappa 25","MOVE_UP","STOP_NUMBER","25","move_direction_disagreement")
        self.assertIsNone(semantic_confirmation("Fai salire di un posto la tappa 25","MOVE_UP"))
        self.assertIsNone(semantic_confirmation("Fai scendere di un posto la tappa 25","MOVE_DOWN"))
        self.assert_abstain("Non spostare la tappa 25","MOVE_UP","STOP_NUMBER","25","denied_move_confirmation")
    def test_context_boundary(self):
        self.assert_abstain("Vorrei informazioni su Merano","ADD_PLACE","PLACE","Merano","contextual_vs_informational_or_direct")
        self.assert_abstain("Portami direttamente a Verbania","ADD_PLACE","PLACE","Verbania","contextual_vs_informational_or_direct")
        self.assertIsNone(semantic_confirmation("Portami anche a Verbania come tappa","ADD_PLACE"))
    def test_ordinal(self):
        self.assert_abstain("Escludi dalle fermate sesta","REMOVE_STOP","STOP_NAME","sesta","ambiguous_stop_name_or_number")
    def test_previous(self):
        text="L'ultimo punto del giro sarà Fossombrone e non quello previsto a Verucchio"
        self.assert_abstain(text,"REPLACE_DESTINATION","PLACE","Fossombrone","missing_previous_place_confirmation")
        self.assertIsNone(reason("Metti Ora come meta",pred("Metti Ora come meta","REPLACE_DESTINATION","PLACE","Ora")))
    def test_negative_number_inherited(self):
        text="Cerca benzina tra -8 minuti"
        self.assertEqual(reason(text,pred(text,"STOP_FUEL","STOP_TIME","8 minuti")),"negative_number")
if __name__=="__main__": unittest.main()
