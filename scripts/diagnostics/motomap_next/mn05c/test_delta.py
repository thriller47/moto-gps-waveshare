import json, tempfile, sqlite3, unittest
from pathlib import Path
from build_delta import *

class Tests(unittest.TestCase):
    def test_strict(self):
        a,b,c=(10,20,1),(11,20,2),(12,20,3)
        p=[a,b,c]; e=pairs([v[:2] for v in p]); exact=pairs(p)
        self.assertEqual(classify(p,[e,exact,False]),"graph_exact")
        self.assertEqual(classify(p,[e,exact,True]),"unaligned_graph_ids")
        self.assertEqual(classify(p,[e,pairs([a,(11,20,99),c]),False]),"different_geometry_or_ids")
        self.assertEqual(classify(p,[e,pairs([a,b]),False]),"different_geometry_or_ids")
        self.assertEqual(classify(p,[e,exact|{pair(c,(13,21,4))},False]),"different_geometry_or_ids")
        self.assertEqual(classify([a,b,a],[e,exact,False]),"repeated_source_pair")
        self.assertEqual(classify(p,None),"absent")
    def test_attributes(self):
        self.assertEqual(attributes(dict(highway="primary",junction="circular",bridge="yes",maxspeed="70")),(1,70,1,1,2))
        self.assertEqual(attributes(dict(highway="service",tunnel="yes",layer="0",maxspeed="30;50")),(3,50,0,0,0))
        self.assertEqual(attributes(dict(highway="trunk",**{"maxspeed:forward":"80","maxspeed:backward":"80"})),(0,80,1,0,0))
    def test_oracle_and_big_ids(self):
        a=(10,20,1);b=(11,20,2);attrs=(3,50,0,0,2)
        self.assertEqual(segment_line(512,b,a,attrs),"512,10,20,1,11,20,2,3,50,0,2")
        oracle=[({"name":"small","box":[10,20,11,21]},set())]
        audit_oracle(oracle,512,[a,b],attrs,bounds([a,b]))
        self.assertEqual(oracle_result(oracle)[0]["sha256"],"523acfb26701c2623ad5ee06217e9a5d61bf017c9294225de17fa7637216cf4f")
        self.assertEqual(POINT.unpack(geom_blob([(10,20,2**40)])),(10,20,2**40))
    def test_archive(self):
        with tempfile.TemporaryDirectory() as td:
            d=Path(td); p=d/"p"; g=d/"g"; (p/"work").mkdir(parents=True);(g/"work").mkdir(parents=True)
            tags={"highway":"service","junction":"circular"}
            rows=[[256,tags,[[1,10,20],[2,11,20],[3,12,20]]],[512,tags,[[4,30,40],[5,31,40]]],
                  [768,tags,[[6,50,60],[7,51,60]]]]
            (p/"work/p0").write_text("".join(json.dumps(r)+"\n" for r in rows))
            (g/"work/g0").write_text("256\t0\t0\t0\t0\t0\t1,2,3,\t10,20\t11,20\t12,20\n"
                                    "512\t0\t0\t0\t0\t0\t4,999,\t30,40\t31,40\n")
            dst=d/"test.sqlite";report=build(p,g,dst)
            self.assertEqual(report["totals"]["graph_exact"],1);self.assertEqual(report["totals"]["replacement_ways"],2)
            with sqlite3.connect(dst) as db:
                self.assertEqual(db.execute("SELECT geom FROM ways WHERE way=256").fetchone(),(None,))
                self.assertEqual(db.execute("SELECT way FROM spatial WHERE minX<=31 AND maxX>=31 AND minY<=40 AND maxY>=40").fetchall(),[(512,)])
                self.assertEqual(db.execute("SELECT junction FROM ways WHERE way=768").fetchone(),(2,))
            with self.assertRaises(FileExistsError):build(p,g,dst)
if __name__=="__main__":unittest.main()
