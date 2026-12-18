import random
import sqlite3
import tempfile
import unittest
from pathlib import Path
from build_delta import PIN,TAR,PBF
from migrate_grid import GRID_SCHEMA, FORMAT as GRID_FORMAT, INDEX, sha, cells, candidates
from compact_delta import (
    POINT, MAX_ID, MAX_POINTS, FORMAT, GEOMETRY, ATTRS,
    pack_attrs, unpack_attrs, encode_geometry, decode_geometry, compact_database,
)

POINTS=[(-180000000,90000000,MAX_ID),(180000000,-90000000,1),
        (180000000,-90000000,2),(-1234567,456789,8589934592)]
GOLDEN = "04ffd3d4ab0180aaea55feffffffffffffffff0180a8a9d702ffd3d4ab01fbffffffffffffffff010000028daeebac01aa8ba256fcffffff3f"
def raw(points):
    return b"".join(POINT.pack(*x) for x in points)

class CompactTests(unittest.TestCase):
    def test_attrs(self):
        for cls in range(4):
            for speed in (5,50,90,140):
                for known in (0,1):
                    for layer in range(-9,10):
                        for junction in range(3):
                            fields=(cls,speed,known,layer,junction)
                            self.assertEqual(unpack_attrs(pack_attrs(*fields)),fields)
        for packed in (-1,1<<18,0,(3<<16)|pack_attrs(0,50,0,0,0)):
            with self.assertRaises(ValueError):
                unpack_attrs(packed)

    def test_golden_and_random_lossless(self):
        original=raw(POINTS)
        self.assertEqual(encode_geometry(original).hex(),GOLDEN)
        self.assertEqual(decode_geometry(bytes.fromhex(GOLDEN)),original)
        rng=random.Random(67)
        for _ in range(200):
            p=[(rng.randint(-180000000,180000000),rng.randint(-90000000,90000000),
                rng.randint(1,MAX_ID)) for _ in range(rng.randint(2,80))]
            self.assertEqual(decode_geometry(encode_geometry(raw(p))),raw(p))
        # Typical road with close coordinates and mostly local IDs.
        p=[(7400000+i*15,44300000+i*20,8000000000+i) for i in range(1000)]
        self.assertLess(len(encode_geometry(raw(p))),len(raw(p))//3)
        self.assertEqual(decode_geometry(encode_geometry(raw(p))),raw(p))

    def test_invalid_geometry(self):
        encoded=encode_geometry(raw(POINTS))
        for bad in (b"",b"\x00",b"\x01",b"\x82\x00"+encoded[1:],
                    b"\x02"+b"\xff"*10+b"\x00"*10,encoded[:-1],encoded+b"\x00",
                    b"\x02"+b"\x00"*6,b"\xff"*10):
            with self.assertRaises(ValueError):
                decode_geometry(bad)
        for bad in (b"",bytes(16),bytes(32),raw([(180000001,0,1),(0,0,2)])):
            with self.assertRaises(ValueError):
                encode_geometry(bad)

    def test_persisted_copy(self):
        with tempfile.TemporaryDirectory() as d:
            old=Path(d)/"grid.sqlite";new=Path(d)/"compact.sqlite"
            a=sqlite3.connect(old)
            a.executescript(GRID_SCHEMA)
            a.executemany("INSERT INTO meta VALUES (?,?)",dict(schema=GRID_FORMAT,complete="1",
                engine=PIN,tar_sha256=TAR,pbf_sha256=PBF,spatial_index=INDEX).items())
            total_bytes=total_points=0
            rows=[(2**33,POINTS),(2**33+1,[(0,0,5),(1000,1000,6)]),
                  (2**33+2,[(-1,-1,MAX_ID),(0,0,1)])]
            for way,points in rows:
                blob=raw(points);total_bytes+=len(blob);total_points+=len(points)
                a.execute("INSERT INTO ways VALUES (?,3,50,1,-2,2,?)",(way,blob))
                x=[p[0] for p in points];y=[p[1] for p in points]
                w,s,e,n=min(x),min(y),max(x),max(y)
                a.execute("INSERT INTO spatial VALUES (?,?,?,?,?)",(way,w,e,s,n))
                ids=cells((w,s,e,n),64)
                if ids is None:a.execute("INSERT INTO spatial_large VALUES (?)",(way,))
                else:a.executemany("INSERT INTO spatial_grid VALUES (?,?)",[(c,way) for c in ids])
            a.execute("INSERT INTO ways VALUES (1,0,90,0,9,0,NULL)")
            a.commit();original=sha(old)
            windows=[dict(name="center",box=[-1,-1,1,1]),
                     dict(name="world",box=[-180000000,-90000000,180000000,90000000])]
            report=dict(db_sha256=original,totals=dict(ways=4,replacement_ways=3,
                replacement_bytes=total_bytes,replacement_points=total_points),oracle=windows)
            result=compact_database(old,new,report)
            self.assertEqual(sha(old),original)
            self.assertEqual(result["compact_rows_verified"],4)
            self.assertEqual(result["schema"],FORMAT)
            self.assertEqual(result["geometry_encoding"],GEOMETRY)
            self.assertEqual(result["attrs_encoding"],ATTRS)
            self.assertEqual(result["index_rows_verified"]["spatial"],3)
            b=sqlite3.connect(new)
            self.assertEqual(b.execute("PRAGMA user_version").fetchone(),(3,))
            self.assertEqual(b.execute("SELECT value FROM meta WHERE key='complete'").fetchone(),("1",))
            for way,*fields,geom in a.execute("SELECT * FROM ways"):
                packed,blob=b.execute("SELECT attrs,geom FROM ways WHERE way=?",(way,)).fetchone()
                self.assertEqual(unpack_attrs(packed),tuple(fields))
                self.assertEqual(decode_geometry(blob) if blob is not None else None,geom)
            for win in windows:
                self.assertEqual(candidates(a,win["box"],True),candidates(b,win["box"],True))
            with self.assertRaises(FileExistsError):
                compact_database(old,new,report)
            a.close();b.close()

if __name__=="__main__":
    unittest.main()
