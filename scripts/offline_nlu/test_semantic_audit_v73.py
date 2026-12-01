import unittest
from semantic_audit_v73 import candidate

class SemanticAuditTests(unittest.TestCase):
    def pred(self,tags,roles):
        return dict(tags=tags,entities=[{"role":r} for r in roles],rejected=[],issues=[],requires_confirmation=False)
    def test_nearby(self):
        p=self.pred(["NEARBY_SERVICE","POI_BAR","SERVICE_ALONG_ROUTE"],[])
        q,r=candidate(p)
        self.assertEqual(r,["nearby_without_route"])
        self.assertIn("SERVICE_ALONG_ROUTE",p["tags"])
        self.assertNotIn("SERVICE_ALONG_ROUTE",q["tags"])
        self.assertTrue(q["requires_confirmation"])
    def test_explicit_anchor(self):
        p=self.pred(["POINT_TO_POINT","POI_BAR","SERVICE_ALONG_ROUTE","MIDPOINT"],["DESTINATION","STOP_LOCATION"])
        q,r=candidate(p)
        self.assertEqual(r,["explicit_stop_anchor"])
        self.assertNotIn("MIDPOINT",q["tags"])
        self.assertEqual(q["entities"],p["entities"])
    def test_weather(self):
        p=self.pred(["POINT_TO_POINT","AVOID_BAD_WEATHER","SERVICE_ALONG_ROUTE"],["DESTINATION"])
        q,r=candidate(p)
        self.assertEqual(r,["weather_without_service"])
        self.assertTrue(q["requires_confirmation"])
        self.assertNotIn("SERVICE_ALONG_ROUTE",q["tags"])
        p["tags"].append("POI_BAR")
        self.assertEqual(candidate(p),(p,[]))
    def test_no_guess(self):
        p=self.pred(["POINT_TO_POINT","SERVICE_ALONG_ROUTE"],["DESTINATION"])
        self.assertEqual(candidate(p),(p,[]))
if __name__=="__main__": unittest.main()
