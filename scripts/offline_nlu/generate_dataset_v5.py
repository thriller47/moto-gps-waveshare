#!/usr/bin/env python3
"""V5 targeted replay; unchanged v4 validation for paired comparisons."""
import json, random, tempfile, sys
from pathlib import Path
from generate_dataset_v4 import build as build_v4
from validate_dataset import validate
ROOT=Path(__file__).resolve().parent
def build(out):
    with tempfile.TemporaryDirectory() as tmp:
        p=Path(tmp)/"v4.jsonl"
        build_v4(p)
        rows=[json.loads(l) for l in p.read_text(encoding="utf-8").splitlines()]
    norm=lambda t:" ".join(t.casefold().split())
    seen={norm(r["text"]) for r in rows}
    for path in (ROOT/"dataset_v2.jsonl",ROOT/"blind_v5.jsonl"):
        seen.update(norm(json.loads(l)["text"]) for l in path.read_text(encoding="utf-8").splitlines())
    rng=random.Random(4705)
    cities=["Bra","Chiusa","Ora","Nizza Monferrato","Mola di Bari","La Spezia","Forte dei Marmi","Ponte di Legno","Passo del Tonale","Colle della Maddalena","Passo di Giau","San Giorgio a Cremano","Città di Castello","Ala","Pace del Mela","Sesto","Cuneo","Alba","Finale Ligure","Dronero"]
    point=["POINT_TO_POINT","CURVY_LOW","ASPHALT_ONLY"]
    nearby=["NEARBY_SERVICE","CURVY_LOW","ASPHALT_ONLY"]
    services=[("un bar","BAR"),("un albergo","HOTEL"),("una trattoria","RESTAURANT"),("un distributore","FUEL"),("un caffè","CAFE")]
    def add(family,parts,tags):
        text=""; entities=[]
        for part in parts:
            if isinstance(part,str): text+=part
            else:
                role,value=part
                entities.append(dict(role=role,start=len(text),end=len(text)+len(value),text=value))
                text+=value
        if norm(text) in seen: return False
        seen.add(norm(text))
        rows.append(dict(id=f"v5-{len(rows)}",group="v5-train-"+family,split="train",text=text,tags=tags,entities=entities))
        return True
    for family,quota in [("contrast",160),("names",200),("spoken",200),("tourism",100),("reject",100)]:
        made=0
        for i in range(20000):
            a,b,c=rng.sample(cities,3)
            d=("DESTINATION",a); w=("WAYPOINT",b); r=("REJECTED_LOCATION",c)
            x,y=rng.sample(services,2)
            if family=="contrast":
                forms=[["no ",y[0]," mi serve ",x[0]],["senti cerco ",x[0]," non ",y[0]," qui vicino"],["non mi interessa ",y[0]," trovami ",x[0]],["qui in zona ",x[0]," mica ",y[0]],["vorrei ",x[0]," anziché ",y[0]],["mi serve ",x[0]," non ",y[0]," grazie"],["per favore ",x[0]," niente ",y[0]],["vicino a me ",x[0]," e non ",y[0]]]
                # 20 ordered pairs x 8 forms, deterministic enumeration.
                pairs=[(x,y) for x in services for y in services if x!=y]
                x,y=pairs[i%20]
                forms=[["no ",y[0]," mi serve ",x[0]],["senti cerco ",x[0]," non ",y[0]," qui vicino"],["non mi interessa ",y[0]," trovami ",x[0]],["qui in zona ",x[0]," mica ",y[0]],["vorrei ",x[0]," anziché ",y[0]],["mi serve ",x[0]," non ",y[0]," grazie"],["per favore ",x[0]," niente ",y[0]],["vicino a me ",x[0]," e non ",y[0]]]
                parts=["per cortesia "] + forms[(i//20)%8]; tags=nearby+["POI_"+x[1]]
            elif family=="names":
                addr=("DESTINATION",rng.choice(["via della Pace","via XX Settembre","piazza della Libertà","corso Italia"])+rng.choice([" "," 7 a ",", "])+a)
                parts=rng.choice([["portami proprio a ",d],["arrivo a ",d," dopo essere passato da ",w],["vai in ",addr],["prima ",w," poi fino a ",d]])
                tags=point
            elif family=="spoken":
                d=("DESTINATION",a.lower()); w=("WAYPOINT",b.lower())
                parts=rng.choice([["allora eh andiamo a ",d," passando da ",w],["senti prima ",w," e poi ",d," va bene"],["mi porti a ",d," per favore"],["facciamo così ",w," e poi arriviamo a ",d]])
                tags=point
            elif family=="tourism":
                noun,tag=rng.choice([("un castello","CASTELLO"),("un museo","MUSEO"),("un lago","LAGO"),("un belvedere","BELVEDERE"),("un parco","PARCO")])
                parts=rng.choice([["andando a ",d," vorrei vedere ",noun],["fammi vedere ",noun," mentre vado a ",d],["durante il viaggio fino a ",d," cerchiamo ",noun]])
                tags=point+["TOURIST_"+tag]
            else:
                parts=rng.choice([["no aspetta non ",r," intendevo ",d],["prima ",w," poi ",d," lascia stare ",r],["facciamo ",d," non ",r," mi raccomando"]])
                tags=point
            made+=int(add(family,parts,tags))
            if made==quota: break
        if made!=quota: raise RuntimeError(f"Exhausted {family}: {made}/{quota}")
    out.parent.mkdir(parents=True,exist_ok=True)
    with tempfile.TemporaryDirectory(dir=out.parent) as tmp:
        p=Path(tmp)/"dataset.jsonl"
        p.write_text("".join(json.dumps(r,ensure_ascii=False)+"\n" for r in rows),encoding="utf-8")
        validate(ROOT/"schema_v3.json",p)
        p.replace(out)
    print("V5: 6260 train, 400 unchanged validation, 5 regression")
if __name__=="__main__": build(Path(sys.argv[1]))
