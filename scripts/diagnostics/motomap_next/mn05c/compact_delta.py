#!/usr/bin/env python3
"""MN05d: lossless compact copy of the Samsung-validated MN05c grid archive."""
import argparse
import json
import sqlite3
import struct
import time
from pathlib import Path
from build_delta import PIN, TAR, PBF
from migrate_grid import (
    NAME as GRID_NAME, REPORT as GRID_REPORT, FORMAT as GRID_FORMAT,
    INDEX, ROWS, REPLACEMENTS, SOURCE_SHA, candidates, ro, sha,
)

NAME = "italy-v7.mn05d.sqlite"
REPORT = "mn05d-report.json"
FORMAT = "mn05d-compact-grid-1"
GEOMETRY = "e6-id-delta-varint-1"
ATTRS = "packed-attrs-1"
# Exact input used for the successful Samsung MN06 baseline, not an arbitrary map.
GRID_SHA = "e972f481e177e590dfeaa2adf17111a024e2b7d0bfd2a2b4b69f8be1e5d404a3"
POINT = struct.Struct("<iiq")
MAX_POINTS = 150000
MAX_ID = (1 << 63) - 1
MAX_UINT = (1 << 64) - 1

SCHEMA = """
PRAGMA application_id=1296977987;
PRAGMA user_version=3;
CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT NOT NULL) WITHOUT ROWID;
CREATE TABLE ways(way INTEGER PRIMARY KEY CHECK(way>0),
    attrs INTEGER NOT NULL CHECK(attrs BETWEEN 0 AND 262143),
    geom BLOB CHECK(geom IS NULL OR length(geom)>=7));
CREATE TABLE spatial(way INTEGER PRIMARY KEY,
    minX INTEGER NOT NULL,maxX INTEGER NOT NULL,minY INTEGER NOT NULL,maxY INTEGER NOT NULL);
CREATE TABLE spatial_grid(cell INTEGER NOT NULL,way INTEGER NOT NULL,
    PRIMARY KEY(cell,way)) WITHOUT ROWID;
CREATE TABLE spatial_large(way INTEGER PRIMARY KEY);
"""
TABLES = {
    "spatial": "way",
    "spatial_grid": "cell,way",
    "spatial_large": "way",
}

def pack_attrs(cls, speed, known, layer, junction):
    if not (0 <= cls <= 3 and 5 <= speed <= 140 and known in (0,1)
            and -9 <= layer <= 9 and 0 <= junction <= 2):
        raise ValueError("Invalid source attributes")
    return cls | (speed << 2) | (known << 10) | ((layer+9) << 11) | (junction << 16)

def unpack_attrs(value):
    if not 0 <= value < (1 << 18):
        raise ValueError("Invalid packed attributes")
    fields = (value & 3, (value >> 2) & 255, (value >> 10) & 1,
              ((value >> 11) & 31)-9, (value >> 16) & 3)
    if pack_attrs(*fields) != value:
        raise ValueError("Noncanonical packed attributes")
    return fields

def put_varint(out, number):
    if not 0 <= number <= MAX_UINT:
        raise ValueError("Unsigned varint overflow")
    while number >= 128:
        out.append((number & 127) | 128)
        number >>= 7
    out.append(number)

def zigzag(number):
    return number*2 if number >= 0 else -number*2-1

def unzigzag(number):
    return (number >> 1) ^ -(number & 1)

def get_varint(data, pos):
    value = 0
    for i in range(10):
        if pos >= len(data):
            raise ValueError("Truncated varint")
        b = data[pos]
        pos += 1
        if i == 9 and b > 1:
            raise ValueError("Unsigned varint overflow")
        value |= (b & 127) << (7*i)
        if b < 128:
            if i and b == 0:
                raise ValueError("Noncanonical varint")
            return value,pos
    raise ValueError("Unsigned varint overflow")

def valid_point(x,y,ident):
    if not (-180000000 <= x <= 180000000 and -90000000 <= y <= 90000000
            and 0 < ident <= MAX_ID):
        raise ValueError("Invalid E6 point or node ID")

def encode_geometry(raw):
    if len(raw) % POINT.size or not 2 <= len(raw)//POINT.size <= MAX_POINTS:
        raise ValueError("Invalid source point count")
    out = bytearray()
    put_varint(out, len(raw)//POINT.size)
    px=py=pn=0
    for x,y,n in POINT.iter_unpack(raw):
        valid_point(x,y,n)
        put_varint(out,zigzag(x-px))
        put_varint(out,zigzag(y-py))
        put_varint(out,zigzag(n-pn))
        px,py,pn=x,y,n
    return bytes(out)

def decode_geometry(data):
    count,pos=get_varint(data,0)
    if not 2 <= count <= MAX_POINTS or len(data)-pos < 3*count:
        raise ValueError("Invalid compact point count")
    out=bytearray(count*POINT.size)
    x=y=n=0
    for i in range(count):
        a,pos=get_varint(data,pos); b,pos=get_varint(data,pos); c,pos=get_varint(data,pos)
        x+=unzigzag(a);y+=unzigzag(b);n+=unzigzag(c)
        valid_point(x,y,n)
        POINT.pack_into(out,i*POINT.size,x,y,n)
    if pos != len(data):
        raise ValueError("Trailing compact geometry bytes")
    return bytes(out)

def validate_grid_report(report):
    if not (report.get("schema")==GRID_FORMAT and report.get("complete") is True
            and report.get("engine")==PIN and report.get("tar_sha256")==TAR
            and report.get("pbf_sha256")==PBF and report.get("spatial_index")==INDEX
            and report.get("source_db_sha256")==SOURCE_SHA and report.get("db_sha256")==GRID_SHA
            and report.get("rows_verified")==ROWS and report["totals"]["ways"]==ROWS
            and report["totals"]["replacement_ways"]==REPLACEMENTS
            and report.get("grid_oracle_windows")==12 and len(report["oracle"])==12):
        raise ValueError("Not the MN06-validated Italy V7 grid archive")

def compact_database(source, dest, report):
    """Build and verify a new archive; report supplied by a verified caller."""
    start=time.monotonic()
    if dest.exists():
        raise FileExistsError(dest)
    tmp=dest.with_suffix(dest.suffix+".partial")
    if tmp.exists():
        raise FileExistsError(tmp)
    count=replace=raw_bytes=encoded_bytes=points=0
    db=sqlite3.connect(tmp,uri=True)
    try:
        db.execute("PRAGMA journal_mode=OFF")
        db.execute("PRAGMA synchronous=OFF")
        db.execute("PRAGMA cache_size=-128000")
        db.execute("ATTACH DATABASE ? AS source",(ro(source),))
        meta=dict(db.execute("SELECT key,value FROM source.meta"))
        if (db.execute("PRAGMA source.user_version").fetchone()[0]!=2 or
            db.execute("PRAGMA source.application_id").fetchone()[0]!=1296977987 or
            any(meta.get(k)!=v for k,v in dict(schema=GRID_FORMAT,complete="1",
                engine=PIN,tar_sha256=TAR,pbf_sha256=PBF,spatial_index=INDEX).items())):
            raise ValueError("Unexpected grid source metadata")
        db.executescript(SCHEMA)
        meta.update(schema=FORMAT,geometry_encoding=GEOMETRY,attrs_encoding=ATTRS,
                    source_grid_sha256=report["db_sha256"],complete="0")
        db.executemany("INSERT INTO main.meta VALUES (?,?)",meta.items())
        print("Encode attributes and lossless E6/ID geometry...",flush=True)
        src=db.execute("SELECT way,cls,speed,known,layer,junction,geom FROM source.ways ORDER BY way")
        while batch:=src.fetchmany(2000):
            rows=[]
            for way,*fields,geom in batch:
                value=pack_attrs(*fields)
                encoded=None
                if geom is not None:
                    encoded=encode_geometry(geom)
                    replace+=1
                    raw_bytes+=len(geom)
                    encoded_bytes+=len(encoded)
                    points+=len(geom)//POINT.size
                rows.append((way,value,encoded))
            db.executemany("INSERT INTO main.ways VALUES (?,?,?)",rows)
            count+=len(rows)
            if count%200000==0:
                print(f"Encoded {count:,} ways",flush=True)
        src.close()
        total=report["totals"]
        if (count,replace,raw_bytes,points)!=(total["ways"],total["replacement_ways"],
                   total["replacement_bytes"],total["replacement_points"]):
            raise RuntimeError("Source totals mismatch")
        print("Copy unchanged exact spatial index...",flush=True)
        for table,order in TABLES.items():
            db.execute(f"INSERT INTO main.{table} SELECT * FROM source.{table} ORDER BY {order}")
        db.commit()

        # Verify the persisted copy, not merely encode/decode of transient bytes.
        print("Verify every persisted way and geometry byte...",flush=True)
        src=db.execute("SELECT * FROM source.ways ORDER BY way")
        dst=db.execute("SELECT * FROM main.ways ORDER BY way")
        verified=0
        while True:
            batch=src.fetchmany(2000)
            saved=dst.fetchmany(2000)
            if len(batch)!=len(saved):
                raise RuntimeError("Way count mismatch")
            if not batch:
                break
            for (way,*fields,geom),(new_way,packed,blob) in zip(batch,saved):
                if (way!=new_way or tuple(fields)!=unpack_attrs(packed)
                        or (geom is None)!=(blob is None)
                        or (geom is not None and decode_geometry(blob)!=geom)):
                    raise RuntimeError(f"Persisted way mismatch {way}")
            verified+=len(batch)
            if verified%400000==0:
                print(f"Verified {verified:,} ways",flush=True)
        src.close();dst.close()
        if verified!=count:
            raise RuntimeError("Missing verified rows")
        index_counts={}
        for table,order in TABLES.items():
            a=db.execute(f"SELECT * FROM source.{table} ORDER BY {order}")
            b=db.execute(f"SELECT * FROM main.{table} ORDER BY {order}")
            n=0
            while True:
                batch=a.fetchmany(10000)
                if batch!=b.fetchmany(10000):
                    raise RuntimeError(f"Index copy mismatch {table}")
                if not batch:
                    break
                n+=len(batch)
            a.close();b.close()
            index_counts[table]=n
        if index_counts["spatial"]!=replace:
            raise RuntimeError("Replacement bbox count mismatch")
        db.execute("DETACH DATABASE source")
        old=sqlite3.connect(ro(source),uri=True)
        try:
            for win in report["oracle"]:
                if candidates(old,win["box"],True)!=candidates(db,win["box"],True):
                    raise RuntimeError("Spatial candidate mismatch "+win["name"])
        finally:
            old.close()
        if db.execute("PRAGMA main.integrity_check").fetchall()!=[("ok",)]:
            raise RuntimeError("SQLite integrity check failed")
        db.execute("UPDATE meta SET value='1' WHERE key='complete'")
        db.commit()
    finally:
        db.close()
    tmp.rename(dest)
    return dict(schema=FORMAT,geometry_encoding=GEOMETRY,attrs_encoding=ATTRS,
                db_sha256=sha(dest),db_bytes=dest.stat().st_size,
                source_grid_sha256=report["db_sha256"],source_grid_bytes=source.stat().st_size,
                compact_rows_verified=verified,geometry_raw_bytes=raw_bytes,geometry_encoded_bytes=encoded_bytes,
                geometry_points=points,index_rows_verified=index_counts,
                compact_oracle_windows=len(report["oracle"]),compaction_seconds=time.monotonic()-start)

def convert(source_dir,out):
    source=source_dir/GRID_NAME
    report=json.loads((source_dir/GRID_REPORT).read_text())
    validate_grid_report(report)
    print("Verify baseline SHA-256...",flush=True)
    if source.stat().st_size!=report["db_bytes"] or sha(source)!=GRID_SHA:
        raise ValueError("Source DB size or SHA-256 mismatch")
    out.mkdir(parents=True,exist_ok=False)
    result=compact_database(source,out/NAME,report)
    report.update(result)
    report["limitations"].append("Lossless E6/ID delta-varints and packed attributes; no change to physical topology or geometry.")
    tmp=out/(REPORT+".partial")
    tmp.write_text(json.dumps(report,indent=2)+"\n")
    tmp.rename(out/REPORT)
    print(json.dumps(result,indent=2),flush=True)
    print("READY:",out,flush=True)

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source",type=Path,help="MN05c grid directory, or its parent build root")
    parser.add_argument("out",type=Path,help="New output directory; must not exist")
    args=parser.parse_args()
    source=args.source
    if not (source/GRID_REPORT).is_file():
        choices=[]
        for path in source.glob("*/"+GRID_REPORT):
            try:
                spec=json.loads(path.read_text())
                validate_grid_report(spec)
                if (path.parent/GRID_NAME).stat().st_size==spec["db_bytes"]:
                    choices.append(path.parent)
            except (OSError,ValueError,KeyError,TypeError):
                continue
        if not choices:
            parser.error("No grid archive matching the successful MN06 report in "+str(source))
        source=max(choices,key=lambda p:(p.stat().st_mtime,str(p)))
    print("Source:",source,flush=True)
    convert(source,args.out)

if __name__=="__main__":
    main()
