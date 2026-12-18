#!/usr/bin/env python3
"""MN05c: exact conservative OSM supplement to one pinned Valhalla graph.
No routing semantics; only source-way geometry and v4 attributes.
"""
import argparse, collections, hashlib, json, math, os, re, sqlite3, struct, time
from pathlib import Path
from mn05b_reference import coverage

PIN = "abbd278e78696df3ddb40388db770369ba7d7d19"
TAR = "a2fbde33657af3c79998cca0bf635d35a66342f50c84f4bcd6e711260db7a0ed"
PBF = "3ef9eef64d95d1190f85b6ab457c15b38003a75113ab9adad483c95e4f27ade4"
KEEP = dict(motorway=0,motorway_link=0,trunk=0,trunk_link=0,primary=1,primary_link=1,
            secondary=2,secondary_link=2,tertiary=2,tertiary_link=2,residential=3,unclassified=3,service=3)
LIMITS = {"it:urban":50,"it:rural":90,"it:trunk":110,"it:motorway":130,"it:living_street":20}
POINT = struct.Struct("<iiq")
SCHEMA = """
PRAGMA application_id=1296977987;
PRAGMA user_version=1;
CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT NOT NULL) WITHOUT ROWID;
CREATE TABLE ways(
 way INTEGER PRIMARY KEY CHECK(way>0),
 cls INTEGER NOT NULL CHECK(cls BETWEEN 0 AND 3),
 speed INTEGER NOT NULL CHECK(speed BETWEEN 5 AND 140),
 known INTEGER NOT NULL CHECK(known IN(0,1)),
 layer INTEGER NOT NULL CHECK(layer BETWEEN -9 AND 9),
 junction INTEGER NOT NULL CHECK(junction BETWEEN 0 AND 2),
 geom BLOB CHECK(geom IS NULL OR (length(geom)>=32 AND length(geom)%16=0))
);
CREATE VIRTUAL TABLE spatial USING rtree_i32(way,minX,maxX,minY,maxY);
"""
def parse_speed(raw):
    if not isinstance(raw,str) or not raw.strip(): return None
    vals=[]
    for token in raw.lower().split(";"):
        token=token.strip()
        m=re.fullmatch(r"(\d{1,3})(?:\s*(?:km/h|kmh|kph))?",token)
        v=LIMITS.get(token, int(m.group(1)) if m else None)
        if v is None or not 5<=v<=140:return None
        vals.append(v)
    return vals[0] if len(set(vals))==1 else None
def attributes(t):
    cls=KEEP[t["highway"]]
    s=parse_speed(t.get("maxspeed"))
    if s is None and not str(t.get("maxspeed","")).strip():
        f,b=parse_speed(t.get("maxspeed:forward")),parse_speed(t.get("maxspeed:backward"))
        if f is not None and f==b:s=f
    layer=str(t.get("layer","")).strip()
    if re.fullmatch(r"-?\d{1,2}",layer): lv=max(-9,min(9,int(layer)))
    elif t.get("bridge","no") not in ("no","false","0"):lv=1
    elif t.get("tunnel","no") not in ("no","false","0"):lv=-1
    else:lv=0
    return cls,s if s is not None else (110,90,70,50)[cls],int(s is not None),lv,{"roundabout":1,"circular":2}.get(t.get("junction"),0)
def point(n):
    ident,x,y=n
    if not (isinstance(ident,int) and 0<ident<2**63 and isinstance(x,int) and isinstance(y,int)
            and -180_000_000<=x<=180_000_000 and -90_000_000<=y<=90_000_000):
        raise ValueError(f"invalid node {n}")
    return x,y,ident
def pair(a,b):return (a,b) if a<=b else (b,a)
def pairs(pts):return {pair(a,b) for a,b in zip(pts,pts[1:])}
def geom_blob(pts):return b"".join(POINT.pack(*p) for p in pts)
def bounds(pts):
    xs,ys=zip(*((p[0],p[1]) for p in pts))
    return min(xs),max(xs),min(ys),max(ys)
def read_graph(file):
    # For every graph record keep exact E6 edge pairs + aligned OSM node pairs.
    # An equal count alone is not proof: compare joint (coord, id) endpoints.
    out={}
    with file.open() as f:
        for line in f:
            a=line.rstrip("\n").split("\t")
            w=int(a[0])
            if w<=0 or len(a)<7:raise ValueError("invalid graph record")
            ns=[int(x) for x in a[6].split(",") if x]
            xy=[tuple(map(int,s.split(","))) for s in a[7:]]
            if any(len(p)!=2 or not -180000000<=p[0]<=180000000 or not -90000000<=p[1]<=90000000 for p in xy):raise ValueError("bad graph coordinate")
            edges,anchored,bad=out.setdefault(w,[set(),set(),False])
            edges.update(pairs(xy))
            if len(xy)<2 or len(ns)!=len(xy) or any(n<=0 or n>=2**63 for n in ns):
                out[w][2]=True
            else:
                anchored.update(pairs([(x,y,n) for (x,y),n in zip(xy,ns)]))
    return out
def classify(pts,g):
    src=pairs(pts)
    if g is None or not g[0]:return "absent"
    # Exact same unordered source adjacency set, with no synthetic/inexact
    # geometry admitted. Repeated source adjacency retains the whole way.
    if len(src)!=len(pts)-1:return "repeated_source_pair"
    edges,anchored,bad=g
    if bad:return "unaligned_graph_ids"
    if anchored!=src:return "different_geometry_or_ids"
    return "graph_exact"
def hit(a,b,q):
    w,s,e,n=q;lo,hi=0.,1.
    for p,v in zip((a[0]-b[0],b[0]-a[0],a[1]-b[1],b[1]-a[1]),
                   (a[0]-w,e-a[0],a[1]-s,n-a[1])):
        if p==0:
            if v<0:return False
        else:
            t=v/p
            if p<0:lo=max(lo,t)
            else:hi=min(hi,t)
            if lo>hi:return False
    return True
def windows():
    result=[]
    for name,x,y in (("cuneo",7.551,44.389),("dense",7.55,44.40),
                     ("sestriere",6.878,44.957),("motorway",7.62,44.49)):
        for r in (250,500,1500):
            dy=r/111195.;dx=dy/math.cos(math.radians(y))
            result.append(dict(name=f"{name}-{r}",box=[math.floor((x-dx)*1e6),math.floor((y-dy)*1e6),
                         math.ceil((x+dx)*1e6),math.ceil((y+dy)*1e6)]))
    return result
def segment_line(w,a,b,attrs):
    left,right=pair(a,b)
    cls,speed,known,layer,junction=attrs
    return ",".join(map(str,(w,*left,*right,cls,speed,layer,junction)))
def audit_oracle(oracle,w,pts,attrs,bb):
    minx,maxx,miny,maxy=bb
    for win,lines in oracle:
        a,b,c,d=win["box"]
        if minx>c or maxx<a or miny>d or maxy<b:continue
        for p,q in zip(pts,pts[1:]):
            if hit(p,q,win["box"]):lines.add(segment_line(w,p,q,attrs))
def oracle_result(oracle):
    return [dict(win,count=len(lines),sha256=hashlib.sha256("".join(s+"\n" for s in sorted(lines)).encode("ascii")).hexdigest())
            for win,lines in oracle]

def check_inputs(pdir,gdir):
    for d, name, schema in [(pdir,"mn05-report.json","mn05-conservative-1"),(gdir,"mn05b-report.json","mn05b-strip-1")]:
        report=json.loads((d/name).read_text())
        if report.get("complete") is not True:raise ValueError(f"incomplete {name}")
        if schema and report.get("schema")!=schema:raise ValueError("unexpected MN05b schema")
        hashes=(d/"input-sha256.txt").read_text().splitlines()
        if [line.split()[0] for line in hashes]!=[TAR,PBF]:raise ValueError(f"{d}: wrong PBF/TAR")
    b=json.loads((gdir/"mn05b-report.json").read_text())["totals"]
    if (b["ways"],b["segments"],b["absent_ways"])!=(4106642,33041335,23623):raise ValueError("unexpected national totals")
    return b
def build(pdir,gdir,dest,expected=None):
    if dest.exists():raise FileExistsError(dest)
    tmp=dest.with_suffix(dest.suffix+".partial")
    if tmp.exists():raise FileExistsError(tmp)
    start=time.monotonic();c=collections.Counter();classes=collections.defaultdict(collections.Counter)
    db=sqlite3.connect(tmp)
    try:
        db.execute("PRAGMA journal_mode=OFF")
        db.execute("PRAGMA synchronous=OFF")
        db.execute("PRAGMA temp_store=MEMORY")
        db.executescript(SCHEMA)
        db.executemany("INSERT INTO meta VALUES (?,?)",[
            ("schema","mn05c-exact-1"),("engine",PIN),("tar_sha256",TAR),("pbf_sha256",PBF),
            ("attribution","OpenStreetMap contributors (ODbL)"),("complete","0")])
        for i in range(256 if expected is not None else 1):
            graph=read_graph(gdir/"work"/f"g{i}")
            rows=[];indexes=[]
            with (pdir/"work"/f"p{i}").open() as f:
                for line in f:
                    w,t,nodes=json.loads(line);pts=[point(n) for n in nodes]
                    if not isinstance(w,int) or w<=0 or w%256!=i or len(pts)<2:raise ValueError(f"invalid source way {w}")
                    g=graph.get(w)
                    reason=classify(pts,g)
                    repl=reason!="graph_exact"
                    # Separately count MN05b same-way strip coverage; this is
                    # NOT used to qualify topology or to suppress geometry.
                    ge=g[0] if g else set()
                    missing=0
                    for a,b in zip(pts,pts[1:]):
                        A,B=a[:2],b[:2]
                        if pair(A,B) not in ge:
                            L,cov=coverage(A,B,ge,.25)
                            if L-cov>1e-6:missing+=1
                    m=classes[t["highway"]];m[reason]+=1;m["ways"]+=1;m["segments"]+=len(pts)-1
                    m["strip_unproven_segments_025"]+=missing
                    m["strip_candidate_ways_025"]+=bool(missing)
                    if repl:
                        blob=geom_blob(pts);indexes.append((w,*bounds(pts)))
                        m["replacement_points"]+=len(pts);m["replacement_bytes"]+=len(blob);m["replacement_ways"]+=1
                    else:blob=None
                    rows.append((w,*attributes(t),blob))
            db.executemany("INSERT INTO ways VALUES (?,?,?,?,?,?,?)",rows)
            db.executemany("INSERT INTO spatial VALUES (?,?,?,?,?)",indexes)
            db.commit()
            if i%16==15 or expected is None:print(f"bucket {i+1}: {len(rows)} ways",flush=True)
        for v in classes.values():c.update(v)
        if expected is not None:
            if (c["ways"], c["segments"], c["absent"], c["strip_unproven_segments_025"]) != (expected["ways"], expected["segments"], expected["absent_ways"], expected["segments"]-expected["full_0.25"]):
                raise RuntimeError("National input totals differ from MN05b; do not install")
        # Audit all persisted rows/bytes against source, not a sample.
        checked=0;oracle=[(win,set()) for win in windows()]
        for i in range(256 if expected is not None else 1):
            with (pdir/"work"/f"p{i}").open() as f:
                for line in f:
                    w,t,ns=json.loads(line);pts=[point(n) for n in ns]
                    row=db.execute("SELECT cls,speed,known,layer,junction,geom FROM ways WHERE way=?",(w,)).fetchone()
                    if row is None or row[:5]!=attributes(t):raise RuntimeError(f"attribute mismatch {w}")
                    bb=bounds(pts)
                    audit_oracle(oracle,w,pts,attributes(t),bb)
                    idx=db.execute("SELECT minX,maxX,minY,maxY FROM spatial WHERE way=?",(w,)).fetchone()
                    if row[5] is not None:
                        if row[5]!=geom_blob(pts) or idx!=bb:raise RuntimeError(f"geometry/index mismatch {w}")
                    elif idx is not None:raise RuntimeError(f"unexpected spatial row {w}")
                    checked+=1
            if i%32==31:print(f"verified {i+1} buckets",flush=True)
        if checked!=c["ways"] or db.execute("SELECT count(*) FROM ways").fetchone()[0]!=checked:raise RuntimeError("row count mismatch")
        if db.execute("SELECT count(*) FROM spatial").fetchone()[0]!=c["replacement_ways"]:raise RuntimeError("spatial count mismatch")
        if db.execute("PRAGMA integrity_check").fetchall()!=[("ok",)]:raise RuntimeError("SQLite integrity")
        if db.execute("SELECT rtreecheck('spatial')").fetchone()!=("ok",):raise RuntimeError("RTree integrity")
        db.execute("UPDATE meta SET value='1' WHERE key='complete'")
        db.commit()
    finally:db.close()
    # Read-only final validation before publication.
    with sqlite3.connect(f"{tmp.resolve().as_uri()}?mode=ro",uri=True) as db:
        if db.execute("SELECT value FROM meta WHERE key='complete'").fetchone()!=("1",):raise RuntimeError("Incomplete final DB")
    os.replace(tmp,dest)
    sha=hashlib.sha256()
    with dest.open("rb") as f:
        for block in iter(lambda:f.read(1024*1024),b""):sha.update(block)
    report=dict(schema="mn05c-exact-1",complete=True,engine=PIN,tar_sha256=TAR,pbf_sha256=PBF,
                db_sha256=sha.hexdigest(),db_bytes=dest.stat().st_size,seconds=time.monotonic()-start,
                totals=dict(c),classes={k:dict(v) for k,v in classes.items()},rows_verified=checked,oracle=oracle_result(oracle),
                limitations=["Full way replaces graph records for the same way ID; not additive.",
                "Exact joint ID/E6 adjacency equality is a conservative static criterion, not on-device topology or routing parity.",
                "Source attributes preserve v4 semantics; known=0 means class fallback, not a verified road limit.",
                "RTree indexes complete replacement-way bounds; exact line intersection is required on query.",
                "Data not a certified coverage polygon; no routing, SpeedPack or live selection use."])
    return report

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("mn05",type=Path);p.add_argument("mn05b",type=Path);p.add_argument("out",type=Path)
    a=p.parse_args();exp=check_inputs(a.mn05,a.mn05b);a.out.mkdir(parents=True,exist_ok=False)
    report=build(a.mn05,a.mn05b,a.out/"italy-v7.mn05c.sqlite",exp)
    (a.out/"mn05c-report.json").write_text(json.dumps(report,indent=2)+"\n")
    print(json.dumps(report["totals"],indent=2))
if __name__=="__main__":main()
