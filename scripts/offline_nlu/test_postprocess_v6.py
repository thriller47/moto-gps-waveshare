"""Pure Python tests for the experimental post-processor."""
import unittest
from postprocess_v6 import postprocess

def pred(text,names,tags=None,issues=None,rejected=()):
    def ent(role,name):
        a=text.index(name)
        return dict(role=role,start=a,end=a+len(name),text=name)
    issues=["destination_count"] if issues is None else issues
    return dict(tags=["POINT_TO_POINT"] if tags is None else tags,
                entities=[ent(role,name) for role,name in names],
                rejected=[ent(role,name) for role,name in rejected],
                issues=issues,requires_confirmation=bool(issues),mode_confidence=.99)

class TestPost(unittest.TestCase):
    def test_lists(self):
        for text,names in [
            ("In ordine: Matera, Passo della Sentinella, ultima fermata Pietrapertosa",["Matera","Passo della Sentinella","Pietrapertosa"]),
            ("in ordine alba asti ultima fermata torino",["alba","asti","torino"]),
            ("in ordine alba destinazione finale torino",["alba","torino"]),
            ("In ordine: Alba, Asti, Bra, arrivo a Torino.",["Alba","Asti","Bra","Torino."]),
        ]:
            with self.subTest(text=text):
                p=pred(text,[("WAYPOINT",n) for n in names])
                out,changes=postprocess(text,p)
                self.assertEqual(out["entities"][-1]["role"],"DESTINATION")
                self.assertEqual(out["entities"][-1]["text"],names[-1].rstrip("."))
                self.assertTrue(out["requires_confirmation"])
                self.assertEqual(out["issues"],["postprocess_destination_review"])
                self.assertEqual(p["entities"][-1]["role"],"WAYPOINT")
                self.assertTrue(changes)
                self.assertEqual(postprocess(text,out),(out,[]))

    def test_merged_waypoint_requires_review(self):
        text="in ordine lago di san giuliano melfi ultima fermata castelmezzano"
        p=pred(text,[("WAYPOINT","lago di san giuliano melfi"),("WAYPOINT","castelmezzano")])
        out,_=postprocess(text,p)
        self.assertEqual(out["entities"][0]["text"],"lago di san giuliano melfi")
        self.assertEqual(out["entities"][1]["role"],"DESTINATION")
        self.assertTrue(out["requires_confirmation"])

    def test_ambiguous(self):
        for text,names in [
            ("passiamo da alba e asti",["alba","asti"]),
            ("in ordine alba asti",["alba","asti"]),
            ("in ordine alba non ultima fermata asti",["alba","asti"]),
            ("in ordine alba ultima fermata asti forse",["alba","asti"]),
            ("in ordine alba infine asti",["alba","asti"]),
            ("in ordine alba ultima fermata asti ma non torino",["alba","asti"]),
        ]:
            with self.subTest(text=text):
                p=pred(text,[("WAYPOINT",n) for n in names])
                self.assertEqual(postprocess(text,p),(p,[]))

    def test_conflicts(self):
        text="in ordine alba ultima fermata asti"
        w=[("WAYPOINT","alba"),("WAYPOINT","asti")]
        for p in [
            pred(text,w,tags=["ROUND_TRIP"]),
            pred(text,w,tags=["POINT_TO_POINT","SERVICE_ALONG_ROUTE","POI_CAFE"]),
            pred(text,w,issues=["destination_count","other_issue"]),
            pred(text,[("DESTINATION","alba"),("WAYPOINT","asti")],issues=[]),
            pred(text,w,rejected=[("REJECTED_LOCATION","ordine")]),
        ]:
            self.assertEqual(postprocess(text,p),(p,[]))

    def test_offsets(self):
        text="vai a Sant'Agata, via Roma 8/A."
        p=pred(text,[("DESTINATION","Sant'Agata, via Roma 8/A.")],issues=[])
        out,changes=postprocess(text,p)
        e=out["entities"][0]
        self.assertEqual(e["text"],"Sant'Agata, via Roma 8/A")
        self.assertEqual(text[e["start"]:e["end"]],e["text"])
        self.assertEqual(len(changes),1)
        self.assertEqual(p["entities"][0]["text"],"Sant'Agata, via Roma 8/A.")

    def test_rejected_duration(self):
        text="non Alba, per 2.5 ore."
        p=pred(text,[("DURATION","2.5 ore.")],issues=[],rejected=[("REJECTED_LOCATION","Alba,")])
        out,_=postprocess(text,p)
        self.assertEqual(out["rejected"][0]["text"],"Alba")
        self.assertEqual(out["rejected"][0]["role"],"REJECTED_LOCATION")
        self.assertEqual(out["entities"][0]["text"],"2.5 ore.")

    def test_invalid_span(self):
        p=pred("alba",[("DESTINATION","alba")],issues=[])
        p["entities"][0]["end"]=3
        with self.assertRaises(ValueError):
            postprocess("alba",p)

if __name__=="__main__":
    unittest.main()
