#!/usr/bin/env python3
"""Convert the verified MN05c Italy V7 archive for Android, without PBF/TAR rebuild."""
import argparse
import hashlib
import json
import sqlite3
import time
from pathlib import Path
from build_delta import PIN, TAR, PBF, SCHEMA

NAME = "italy-v7.mn05c.sqlite"
REPORT = "mn05c-report.json"
FORMAT = "mn05c-exact-grid-1"
INDEX = "grid-e6-20000-v1"
STEP = 20000
STRIDE = 9001
MAX_WAY_CELLS = 64
MAX_QUERY_CELLS = 400
ROWS = 4106642
REPLACEMENTS = 2024101
SOURCE_SHA = "13f0dc245779f90a65079610c74fcbddd9e569c488d2b3142feca6737b2c6ba4"

GRID_SCHEMA = SCHEMA.replace("user_version=1", "user_version=2").replace(
    "CREATE VIRTUAL TABLE spatial USING rtree_i32(way,minX,maxX,minY,maxY);",
    """CREATE TABLE spatial(way INTEGER PRIMARY KEY,
        minX INTEGER NOT NULL,maxX INTEGER NOT NULL,minY INTEGER NOT NULL,maxY INTEGER NOT NULL);
    CREATE TABLE spatial_grid(cell INTEGER NOT NULL,way INTEGER NOT NULL,
        PRIMARY KEY(cell,way)) WITHOUT ROWID;
    CREATE TABLE spatial_large(way INTEGER PRIMARY KEY);""")
assert "VIRTUAL TABLE" not in GRID_SCHEMA

def cells(box, cap):
    w, s, e, n = box
    if not (-180000000 <= w <= e <= 180000000 and -90000000 <= s <= n <= 90000000):
        raise ValueError(f"Invalid E6 box: {box}")
    x0, x1 = (w + 180000000)//STEP, (e + 180000000)//STEP
    y0, y1 = (s + 90000000)//STEP, (n + 90000000)//STEP
    if (x1-x0+1)*(y1-y0+1) > cap:
        return None
    return [x*STRIDE+y for x in range(x0,x1+1) for y in range(y0,y1+1)]

def candidates(db, box, grid):
    w,s,e,n = box
    ids = cells(box, MAX_QUERY_CELLS) if grid else None
    args = (e,w,n,s)
    if ids is None:
        sql = "SELECT s.way FROM spatial s"
    else:
        sql = ("WITH candidate(way) AS (SELECT way FROM spatial_grid WHERE cell IN ("
               + ",".join("?" for _ in ids) + ") UNION SELECT way FROM spatial_large)"
               " SELECT s.way FROM candidate c JOIN spatial s ON s.way=c.way")
        args = (*ids,*args)
    return {row[0] for row in db.execute(sql+" WHERE s.minX<=? AND s.maxX>=? AND s.minY<=? AND s.maxY>=?",args)}

def sha(path):
    digest=hashlib.sha256()
    with path.open("rb") as f:
        for block in iter(lambda:f.read(1024*1024),b""):
            digest.update(block)
    return digest.hexdigest()

def ro(path):
    return path.resolve().as_uri() + "?mode=ro"

def migrate_database(source, dest, report):
    """Build an isolated new file; no write to the source even on failure."""
    start=time.monotonic()
    if dest.exists():
        raise FileExistsError(dest)
    tmp=dest.with_suffix(dest.suffix+".partial")
    if tmp.exists():
        raise FileExistsError(tmp)
    db=sqlite3.connect(tmp,uri=True)
    try:
        db.execute("PRAGMA journal_mode=OFF")
        db.execute("PRAGMA synchronous=OFF")
        db.execute("PRAGMA cache_size=-128000")
        db.execute("ATTACH DATABASE ? AS source",(ro(source),))
        meta=dict(db.execute("SELECT key,value FROM source.meta"))
        if (db.execute("PRAGMA source.user_version").fetchone()[0]!=1 or
            db.execute("PRAGMA source.application_id").fetchone()[0]!=1296977987 or
            any(meta.get(k)!=v for k,v in dict(schema="mn05c-exact-1",complete="1",
                engine=PIN,tar_sha256=TAR,pbf_sha256=PBF).items())):
            raise ValueError("Unexpected source metadata")
        print("Copy ways and bounds...",flush=True)
        db.executescript(GRID_SCHEMA)
        meta.update(schema=FORMAT,spatial_index=INDEX,complete="0")
        db.executemany("INSERT INTO main.meta VALUES (?,?)",meta.items())
        db.execute("INSERT INTO main.ways SELECT * FROM source.ways ORDER BY way")
        db.execute("INSERT INTO main.spatial SELECT * FROM source.spatial ORDER BY way")
        count=0
        grid_rows=0
        large_rows=0
        cursor=db.execute("SELECT way,minX,maxX,minY,maxY FROM main.spatial ORDER BY way")
        while batch:=cursor.fetchmany(10000):
            grid=[]
            large=[]
            for way,w,e,s,n in batch:
                ids=cells((w,s,e,n),MAX_WAY_CELLS)
                if ids is None:
                    large.append((way,))
                else:
                    grid.extend((cell,way) for cell in ids)
            db.executemany("INSERT INTO spatial_grid VALUES (?,?)",sorted(grid))
            db.executemany("INSERT INTO spatial_large VALUES (?)",large)
            count+=len(batch)
            grid_rows+=len(grid)
            large_rows+=len(large)
            if count%200000==0:
                print(f"Indexed {count:,} replacements",flush=True)
        cursor.close()
        db.commit()
        total=report["totals"]
        def scalar(sql):
            return db.execute(sql).fetchone()[0]
        if (scalar("SELECT count(*) FROM main.ways")!=total["ways"] or
            count!=total["replacement_ways"] or
            scalar("SELECT count(*) FROM main.spatial_grid")!=grid_rows or
            scalar("SELECT count(*) FROM main.spatial_large")!=large_rows or
            scalar("SELECT count(*) FROM main.ways WHERE geom IS NOT NULL")!=count):
            raise RuntimeError("Count mismatch")
        print("Verify all attributes and geometry bytes...",flush=True)
        if scalar("""SELECT count(*) FROM main.ways w JOIN source.ways a USING(way)
            WHERE w.cls!=a.cls OR w.speed!=a.speed OR w.known!=a.known OR
                  w.layer!=a.layer OR w.junction!=a.junction OR w.geom IS NOT a.geom"""):
            raise RuntimeError("Way copy mismatch")
        # Read both sorted tables in batches, including IDs and all 4 bounds.
        a=db.execute("SELECT * FROM source.spatial ORDER BY way")
        b=db.execute("SELECT * FROM main.spatial ORDER BY way")
        while True:
            batch=a.fetchmany(10000)
            if batch!=b.fetchmany(10000):
                raise RuntimeError("Bounds copy mismatch")
            if not batch:
                break
        a.close();b.close()
        db.execute("DETACH DATABASE source")
        print("Compare original spatial candidates in oracle windows...",flush=True)
        old=sqlite3.connect(ro(source),uri=True)
        try:
            for win in report["oracle"]:
                if candidates(old,win["box"],False)!=candidates(db,win["box"],True):
                    raise RuntimeError("Grid candidate mismatch: "+win["name"])
        finally:
            old.close()
        if db.execute("PRAGMA main.integrity_check").fetchall()!=[("ok",)]:
            raise RuntimeError("SQLite integrity check failed")
        db.execute("UPDATE meta SET value='1' WHERE key='complete'")
        db.commit()
    finally:
        db.close()
    # No RTree schema is shipped to Android at all.
    tmp.rename(dest)
    return dict(schema=FORMAT,spatial_index=INDEX,db_sha256=sha(dest),
                db_bytes=dest.stat().st_size,grid_rows=grid_rows,large_ways=large_rows,
                grid_oracle_windows=len(report["oracle"]),conversion_seconds=time.monotonic()-start)

def convert(source_dir, out):
    source=source_dir/NAME
    report=json.loads((source_dir/REPORT).read_text())
    if not (report.get("schema")=="mn05c-exact-1" and report.get("complete") is True
            and report.get("engine")==PIN and report.get("tar_sha256")==TAR
            and report.get("pbf_sha256")==PBF and report.get("db_sha256")==SOURCE_SHA
            and report.get("rows_verified")==ROWS and report["totals"]["ways"]==ROWS
            and report["totals"]["replacement_ways"]==REPLACEMENTS
            and len(report["oracle"])==12):
        raise ValueError("Not the verified MN05c Italy V7 report")
    print("Verify SHA-256 of original archive...",flush=True)
    if source.stat().st_size!=report["db_bytes"] or sha(source)!=SOURCE_SHA:
        raise ValueError("Source archive hash/size mismatch")
    out.mkdir(parents=True,exist_ok=False)
    result=migrate_database(source,out/NAME,report)
    report["source_db_sha256"]=SOURCE_SHA
    report["source_db_bytes"]=report["db_bytes"]
    report.update(result)
    report["limitations"]=[s for s in report["limitations"] if not s.startswith("RTree indexes")]
    report["limitations"].append("Grid indexes exact complete replacement-way bounds; exact line intersection is still required.")
    tmp=out/(REPORT+".partial")
    tmp.write_text(json.dumps(report,indent=2)+"\n")
    tmp.rename(out/REPORT)
    print(json.dumps(result,indent=2),flush=True)
    print("READY:",out,flush=True)

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source",type=Path,help="Original MN05c directory, or its parent build root")
    parser.add_argument("out",type=Path,help="New output directory; must not exist")
    args=parser.parse_args()
    source=args.source
    # Convenience: the usual build root may be supplied instead of a dated directory.
    if not (source/REPORT).is_file():
        choices=[]
        for path in source.glob("*/"+REPORT):
            try:
                spec=json.loads(path.read_text())
                if (spec.get("schema")=="mn05c-exact-1" and spec.get("db_sha256")==SOURCE_SHA
                    and (path.parent/NAME).stat().st_size==spec.get("db_bytes")):
                    choices.append(path.parent)
            except (OSError,ValueError):
                continue
        if not choices:
            parser.error("No verified original MN05c archive found in "+str(source))
        source=max(choices,key=lambda p:(p.stat().st_mtime,str(p)))
    print("Source:",source,flush=True)
    convert(source,args.out)

if __name__=="__main__":
    main()
