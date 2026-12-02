import unittest
import numpy as np
from motonlu_v4 import decode, metrics, BIO, TAGS, ROLES
class ThreeHeads(unittest.TestCase):
    def test_role_does_not_split_location(self):
        text="San Michele"
        offsets=[(0,3),(4,7),(7,11)]
        tok=np.full((3,len(BIO)),-10.)
        tok[0,1]=10; tok[1:,2]=10
        roles=np.zeros((3,len(ROLES)))
        roles[0,ROLES.index("WAYPOINT")]=2
        roles[1:,ROLES.index("DESTINATION")]=10
        tags=np.full(len(TAGS),-10.)
        tags[TAGS.index("POINT_TO_POINT")]=10
        p=decode(text,offsets,tok,tags,roles)
        self.assertEqual(p["entities"],[dict(role="DESTINATION",start=0,end=11,text=text)])
        self.assertFalse(p["requires_confirmation"])
    def test_missing_destination(self):
        tags=np.full(len(TAGS),-10.)
        tags[TAGS.index("POINT_TO_POINT")]=10
        p=decode("",[(0,0)],np.zeros((1,len(BIO))),tags,np.zeros((1,len(ROLES))))
        self.assertTrue(p["requires_confirmation"])
    def test_full_exact_includes_rejected(self):
        r=dict(tags=["POINT_TO_POINT"],entities=[dict(role="DESTINATION",start=0,end=4,text="Alba"),dict(role="REJECTED_LOCATION",start=5,end=9,text="Asti")])
        p=dict(tags=r["tags"],entities=r["entities"][:1],rejected=[],requires_confirmation=False)
        score=metrics([r],[p])
        self.assertEqual(score["exact"],1)
        self.assertEqual(score["full_exact"],0)
        self.assertEqual(score["rejected_recall"],0)
        p["rejected"]=r["entities"][1:]
        self.assertEqual(metrics([r],[p])["full_exact"],1)
if __name__=="__main__":
    unittest.main()
