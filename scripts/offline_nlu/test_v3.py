import unittest
import numpy as np
from motonlu_v3 import decode, BIO, TAGS, ROLES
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
if __name__=="__main__":
    unittest.main()
