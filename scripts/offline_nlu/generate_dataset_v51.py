#!/usr/bin/env python3
"""Replay v4 plus targeted contrastive examples; do not reuse the waypoint-heavy v5 additions wholesale."""
import json, random, tempfile, sys
from pathlib import Path
from collections import Counter
from generate_dataset_v4 import build as build_v4
from validate_dataset import validate
ROOT=Path(__file__).resolve().parent
def read(p): return [json.loads(l) for l in p.read_text(encoding="utf-8").splitlines()]
def norm(t): return " ".join(t.casefold().split())
def build(out):
    with tempfile.TemporaryDirectory() as tmp:
        p=Path(tmp)/"v4.jsonl"; build_v4(p); rows=read(p)
    seen={norm(r["text"]) for r in rows}
    forbidden={norm(r["text"]) for p in (ROOT/"dataset_v2.jsonl",ROOT/"blind_v5.jsonl") for r in read(p)}
    selected=read(ROOT/"user_train_v51.jsonl")
    for r in selected:
        k=norm(r["text"])
        if k in seen or k in forbidden: raise ValueError("Selected example collision: "+r["id"])
        rows.append(r); seen.add(k)
    rng=random.Random(4751)
    point=["POINT_TO_POINT","CURVY_LOW","ASPHALT_ONLY"]
    cities=["Fermo","Prato","Nove","Ora","Chiusa","Bra","Potenza","La Spezia","Narni","Vasto","Ala","Cava de' Tirreni","Strada in Chianti","Bastardo","Trepalle","Paperino","Passo di Giau","Colle del Lys","Santo Stefano Belbo","Borgo San Dalmazzo"]
    services=[("un bar","BAR"),("un albergo","HOTEL"),("una trattoria","RESTAURANT"),("un distributore","FUEL"),("un caffè","CAFE")]
    def add(parts,tags,family):
        text=""; entities=[]
        for part in parts:
            if isinstance(part,str): text+=part
            else:
                role,value=part; start=len(text); text+=value
                entities.append(dict(role=role,start=start,end=len(text),text=value))
        k=norm(text)
        if k in seen or k in forbidden: return False
        seen.add(k); rows.append(dict(id=f"v51-{len(rows)}",group="v51-train-"+family,split="train",text=text,tags=tags,entities=entities))
        return True
    pairs=[(x,y) for x in services for y in services if x!=y]
    for i,(x,y) in enumerate(pairs):
        for prefix in ["ascolta bene: ","facciamo così: ","per favore, "]:
            for parts in [[prefix,"non cerco ",y[0],", mi serve ",x[0]," nei dintorni"],[prefix,"qui vicino vorrei ",x[0],", non ",y[0]]]:
                add(parts,["NEARBY_SERVICE","CURVY_LOW","ASPHALT_ONLY","POI_"+x[1]],"service")
    for a in cities:
        d=("DESTINATION",a)
        for parts in [["senti portami a ",d," che ho un appuntamento"],["metti come arrivo ",d,", poi chiamo mio fratello"],["andiamo a ",d," senza fermarci a parlare"],["mi porti proprio a ",d," il paese intendo"],["vai in ",("DESTINATION","via della Libertà 7, "+a)," che mi aspettano"]]:
            add(parts,point,"single")
        b=rng.choice([x for x in cities if x!=a])
        for parts in [["prima ",("WAYPOINT",b)," e poi arriviamo a ",d," per favore"],["non ",("REJECTED_LOCATION",b)," dicevo ",d],["portami a ",d,", non passare per ",("REJECTED_LOCATION",b)]]:
            add(parts,point,"contrast")
        for noun,tag in [("un castello","CASTELLO"),("un museo","MUSEO"),("un belvedere","BELVEDERE")]:
            add(["sulla strada verso ",d," mi piacerebbe vedere ",noun],point+["TOURIST_"+tag],"tourism")
    counts=Counter(r["split"] for r in rows)
    assert counts["validation"]==400 and counts["regression"]==5
    assert 5800<=counts["train"]<=6000, counts
    out.parent.mkdir(parents=True,exist_ok=True)
    with tempfile.TemporaryDirectory(dir=out.parent) as tmp:
        p=Path(tmp)/"dataset.jsonl"
        p.write_text("".join(json.dumps(r,ensure_ascii=False)+"\n" for r in rows),encoding="utf-8")
        validate(ROOT/"schema_v3.json",p)
        p.replace(out)
    print("V5.1 validated:",dict(counts))
if __name__=="__main__": build(Path(sys.argv[1]))
