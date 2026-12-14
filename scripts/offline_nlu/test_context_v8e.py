#!/usr/bin/env python3
import unittest
from collections import Counter
import generate_dataset_v8e as e
from context_numbers_v8e import parse, cardinal, ordinal
from evaluate_context_v8e import candidate,normalize_reference,reason,joint_pair

def pred(text,action,spans,confidence=.99):
    return dict(action=action,confidence=confidence,entities=[
        dict(role=role,start=text.index(value),end=text.index(value)+len(value),text=value,confidence=conf)
        for role,value,conf in spans])

class CorpusTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.rows=e.build()
    def test_counts(self):
        self.assertEqual(Counter(r["split"] for r in self.rows),dict(train=10000,validation=483,blind=483,
            v8a_validation=483,heldout=483,v8b_validation=483,v8b_blind=483,v8c_validation=483,v8c_blind=483,
            v8d_validation=483,v8d_blind=483,v8d_manual=60,manual=200,regression=4))
        self.assertEqual(len(self.rows),15094)
    def test_determinism(self):
        self.assertEqual(e.b.canonical(self.rows),e.b.canonical(e.build()))
    def test_pairs(self):
        groups=Counter(r["family"] for r in self.rows if r["family"].startswith("v8e/train/contrast/"))
        self.assertEqual(len(groups),sum(p[-1] for p in e.PAIRS))
        self.assertEqual(set(groups.values()),{2})
    def test_manual(self):
        self.assertEqual(len(e.manual_rows()),200)
        self.assertEqual(set(r["action"] for r in e.manual_rows()),set(e.ACTIONS))

class NumberTest(unittest.TestCase):
    def test_forms(self):
        for value in ("4","quattro","quarta","quarto","numero quattro","n. 4","n°4","nº 4","4ª","4°","num. 4"):
            self.assertEqual(parse(value),4,value)
        for n in range(1,100):
            for value in (str(n),cardinal(n),ordinal(n),ordinal(n,False)):
                self.assertEqual(parse(value),n,value)
        for value in ("numero","n.","una","un","0","100","-4","3,5","2.5","due e tre","quarta tappa","a"):
            self.assertIsNone(parse(value),value)
        self.assertEqual(parse("ventitré"),23)
        self.assertEqual(parse("novanta"),90)
        self.assertEqual(parse("nono"),9)
    def test_marker_pair(self):
        text="La tappa numero 6 falla una posizione prima"
        p=pred(text,"MOVE_UP",[("STOP_NUMBER","numero",.75),("STOP_NUMBER","6",.98)])
        q=pred(text,"MOVE_UP",[("STOP_NUMBER","6",.98)])
        g,why=candidate(dict(text=text),p,q)
        self.assertIsNone(why)
        self.assertEqual(g["stop_index"],6)
        self.assertEqual([x["text"] for x in g["entities"]],["6"])
        self.assertEqual(len(p["entities"]),2)
        self.assertEqual(joint_pair(p,q),.75)
    def test_attached_marker(self):
        text="Anticipa la tappa n. 4"
        p=pred(text,"MOVE_UP",[("STOP_NUMBER","n. 4",.98)])
        g,why=candidate(dict(text=text),p,p)
        self.assertIsNone(why)
        self.assertEqual(g["entities"][0]["text"],"4")
        self.assertEqual(g["stop_index"],4)
    def test_ordinal_before(self):
        text="Sposta la quarta tappa in alto di una riga"
        p=pred(text,"MOVE_UP",[("STOP_NUMBER","quarta",.98)])
        g,why=candidate(dict(text=text),p,p)
        self.assertIsNone(why)
        self.assertEqual(g["stop_index"],4)
    def test_missing_and_multiple(self):
        for text,spans in [
            ("Sposta la quarta tappa in alto",[]),
            ("Sposta la tappa numero in alto",[("STOP_NUMBER","numero",.99)]),
            ("Sposta la tappa 4 e la tappa 5",[("STOP_NUMBER","4",.99),("STOP_NUMBER","5",.99)]),
            ("Sposta la tappa numero 4 dopo 5 km",[("STOP_NUMBER","5",.99)]),
            ("Sposta il numero 4 verso l'alto",[("STOP_NUMBER","numero",.99),("STOP_NUMBER","4",.99)])]:
            p=pred(text,"MOVE_UP",spans)
            g,why=candidate(dict(text=text),p,p)
            self.assertEqual(g["action"],"REJECT",text)
            self.assertIsNotNone(why,text)
            self.assertNotIn("stop_index",g)
    def test_displacement(self):
        text="Sposta la tappa 4 di 1 posizione in alto"
        p=pred(text,"MOVE_UP",[("STOP_NUMBER","4",.99)])
        g,why=candidate(dict(text=text),p,p)
        self.assertIsNone(why)
        self.assertEqual(g["stop_index"],4)
        text="Sposta la tappa 4 di tre posizioni in alto"
        p=pred(text,"MOVE_UP",[("STOP_NUMBER","4",.99)])
        self.assertEqual(candidate(dict(text=text),p,p)[1],"unsupported_move_displacement")

class GuardTest(unittest.TestCase):
    def decision(self,text,action,spans):
        p=pred(text,action,[(role,val,.99) for role,val in spans])
        return candidate(dict(text=text),p,p)
    def test_preserve_only(self):
        for text,act,spans in [
            ("Manteniamo Arcidosso tra le fermate","ADD_PLACE",[("PLACE","Arcidosso")]),
            ("Manteniamo Caramanico Terme come arrivo senza scegliere Pacentro","REPLACE_DESTINATION",
                [("PREVIOUS_PLACE","Caramanico Terme"),("PLACE","Pacentro")]),
            ("Non cambiare la meta a Alba","REPLACE_DESTINATION",[("PLACE","Alba")]),
            ("Mantieni Alba tra le tappe, non aggiungere nulla","ADD_PLACE",[("PLACE","Alba")]),
            ("La fermata di Pizzo deve rimanere tra le tappe","ADD_PLACE",[("PLACE","Pizzo")]),
            ("Non aggiungere Alba come tappa","ADD_PLACE",[("PLACE","Alba")])]:
            g,why=self.decision(text,act,spans)
            self.assertEqual(g["action"],"REJECT",text)
            self.assertIsNotNone(why,text)
    def test_selective_preserve(self):
        for text,act,spans in [
            ("Mantieni la meta e aggiungi Alba come tappa","ADD_PLACE",[("PLACE","Alba")]),
            ("non cambiare la meta aggiungi alba come tappa","ADD_PLACE",[("PLACE","alba")]),
            ("Aggiungi Alba come tappa ma conserva l'arrivo","ADD_PLACE",[("PLACE","Alba")]),
            ("Mantieni le tappe e cambia la meta in Bra","REPLACE_DESTINATION",[("PLACE","Bra")]),
            ("Scegli Bra come punto finale, non cambiare le tappe","REPLACE_DESTINATION",[("PLACE","Bra")]),
            ("Mantieni la meta e togli la tappa 4","REMOVE_STOP",[("STOP_NUMBER","4")]),
            ("Non toccare l'arrivo, anticipa la tappa 4","MOVE_UP",[("STOP_NUMBER","4")]),
            ("La fermata 4 non deve restare in programma","REMOVE_STOP",[("STOP_NUMBER","4")])]:
            g,why=self.decision(text,act,spans)
            self.assertIsNone(why,text)
            self.assertEqual(g["action"],act,text)
    def test_places(self):
        g,why=self.decision("Inserisci una tappa a Rivisondoli","ADD_PLACE",[("PLACE","Rivisondoli")])
        self.assertIsNone(why)
        g,why=self.decision("Metti Ora come meta","REPLACE_DESTINATION",[("PLACE","Ora")])
        self.assertIsNone(why)
        # Exact offset for bare preposition, not a substring of "tappa".
        text="inserisci una fermata a Rivisondoli"
        p=pred(text,"ADD_PLACE",[("PLACE","Rivisondoli",.99)])
        lo=text.index(" a ")+1
        p["entities"].append(dict(role="PLACE",start=lo,end=lo+1,text="a",confidence=.99))
        self.assertEqual(candidate(dict(text=text),p,p)[0]["action"],"REJECT")
    def test_multiple_edits(self):
        for text,act,spans in [
            ("Aggiungi Tropea e cambia arrivo in Pizzo","ADD_PLACE",[("PLACE","Tropea")]),
            ("Cambia la meta in Pizzo e aggiungi Tropea come tappa","REPLACE_DESTINATION",[("PLACE","Pizzo")])]:
            self.assertEqual(self.decision(text,act,spans)[1],"multiple_edit_confirmation")
        self.assertEqual(self.decision("Trova un bar e un distributore in due tappe distinte","STOP_COFFEE",[])[1],"multiple_request_confirmation")
    def test_inherited_safety(self):
        self.assertEqual(self.decision("Cerca benzina tra -8 minuti","STOP_FUEL",[("STOP_TIME","8 minuti")])[1],"negative_number")
        self.assertEqual(self.decision("Fai salire di un posto la tappa 25","MOVE_DOWN",[("STOP_NUMBER","25")])[1],"move_direction_disagreement")
        self.assertEqual(self.decision("Vorrei informazioni su Merano","ADD_PLACE",[("PLACE","Merano")])[1],"contextual_vs_informational_or_direct")
if __name__=="__main__": unittest.main()
