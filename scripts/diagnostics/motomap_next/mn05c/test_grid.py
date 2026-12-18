import random
import sqlite3
import tempfile
import unittest
from pathlib import Path
from build_delta import PIN, TAR, PBF, SCHEMA
from migrate_grid import migrate_database, candidates, cells, sha, FORMAT, INDEX

class GridTest(unittest.TestCase):
    def test_cells(self):
        self.assertEqual(cells((-180000000,-90000000,-180000000,-90000000),64),[0])
        self.assertEqual(cells((-179980001,-89980001,-179980000,-89980000),64),[0,1,9001,9002])
        self.assertEqual(cells((180000000,90000000,180000000,90000000),64),[18000*9001+9000])
        self.assertIsNone(cells((-180000000,-90000000,180000000,90000000),64))
        with self.assertRaises(ValueError):
            cells((1,1,0,0),64)

    def test_conversion_and_queries(self):
        rng=random.Random(42)
        with tempfile.TemporaryDirectory() as d:
            old=Path(d)/"old.sqlite"
            new=Path(d)/"new.sqlite"
            db=sqlite3.connect(old)
            db.executescript(SCHEMA)
            db.executemany("INSERT INTO meta VALUES (?,?)",dict(schema="mn05c-exact-1",
                complete="1",engine=PIN,tar_sha256=TAR,pbf_sha256=PBF).items())
            boxes=[(-20000,-20000,0,0),(0,0,20000,20000),(-1500000,-1500000,1500000,1500000),
                   (180000000,90000000,180000000,90000000),(-180000000,-90000000,-180000000,-90000000)]
            for _ in range(500):
                x,y=rng.randint(-100000,100000),rng.randint(-100000,100000)
                boxes.append((x,y,x+rng.randint(0,50000),y+rng.randint(0,50000)))
            for i,(w,s,e,n) in enumerate(boxes,2**33):
                db.execute("INSERT INTO ways VALUES (?,3,50,0,0,0,?)",(i,bytes(32)))
                db.execute("INSERT INTO spatial VALUES (?,?,?,?,?)",(i,w,e,s,n))
            db.execute("INSERT INTO ways VALUES (1,1,90,1,0,0,NULL)")
            db.commit()
            original=sha(old)
            wins=[(-180000000,-90000000,180000000,90000000),(0,0,0,0),
                  (-20000,-20000,-20000,-20000),(180000000,90000000,180000000,90000000)]
            for _ in range(100):
                x,y=rng.randint(-150000,150000),rng.randint(-150000,150000)
                wins.append((x,y,x+rng.randint(0,30000),y+rng.randint(0,30000)))
            report=dict(totals=dict(ways=len(boxes)+1,replacement_ways=len(boxes)),
                        oracle=[dict(name=str(i),box=w) for i,w in enumerate(wins)])
            result=migrate_database(old,new,report)
            self.assertEqual(sha(old),original)
            self.assertEqual(result["schema"],FORMAT)
            self.assertEqual(result["spatial_index"],INDEX)
            self.assertGreater(result["large_ways"],0)
            out=sqlite3.connect(new)
            self.assertEqual(out.execute("PRAGMA user_version").fetchone(),(2,))
            self.assertEqual(out.execute("SELECT count(*) FROM sqlite_master WHERE lower(sql) LIKE '%virtual table%'").fetchone(),(0,))
            self.assertEqual(db.execute("SELECT * FROM ways ORDER BY way").fetchall(),
                             out.execute("SELECT * FROM ways ORDER BY way").fetchall())
            # Also compare directly against Python bbox truth, including long ways,
            # shared cell edges, negative coordinates and 64-bit way IDs.
            for w,s,e,n in wins:
                truth={i for i,(a,b,c,d) in enumerate(boxes,2**33) if a<=e and c>=w and b<=n and d>=s}
                self.assertEqual(candidates(out,(w,s,e,n),True),truth)
            self.assertEqual(out.execute("PRAGMA integrity_check").fetchone(),("ok",))
            out.close();db.close()
            with self.assertRaises(FileExistsError):
                migrate_database(old,new,report)

if __name__=="__main__":
    unittest.main()
