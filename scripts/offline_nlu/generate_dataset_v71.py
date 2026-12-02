#!/usr/bin/env python3
"""V7.1: replace 480 redundant V7 rows with role-contrast examples."""
import argparse
from collections import Counter, defaultdict
import heapq
import json
from pathlib import Path
import random
import tempfile

from generate_dataset_v7 import (ROOT,P,QUOTAS,read,sha,skeleton,render,
                                 sample_values,fill_balanced)
from stt_normalize import normalize_row,normalized_key
from validate_dataset import validate

SEED=4771
REPLACE={"route":300,"service":180}
COMPOUND=["Passo della Futa","Passo della Raticosa","Passo del Bocco",
          "Passo delle Radici","Passo del Cerreto","Colle del Nivolet",
          "Colle del Piccolo San Bernardo","Lago di Garda","Lago di Ledro",
          "Borgo San Dalmazzo","San Michele Mondovì","Santo Stefano Belbo",
          "Castelnuovo Don Bosco","Ponte di Legno","Santa Maria Maggiore",
          "Passo del Tonale","Passo del Sempione","Passo di Giau",
          "Passo della Cisa","Passo del Bernina","Colle del Lys",
          "Passo delle Erbe","Passo di Monte Croce","Lago di Viverone",
          "San Giorgio a Cremano","Strada in Chianti","Cava de' Tirreni",
          "Sant'Anna di Vinadio","Colle della Maddalena","Passo del Faiallo"]

def forms():
    # The same surface cues occur with different roles. D/W/S are
    # explicitly annotated by render; no new roles or decoder rules.
    route=[
        "Devo essere dalle parti di {D} per un appuntamento.",
        "Ho degli amici in zona {D}; mi accompagni fin lì?",
        "Ci vediamo nei dintorni di {D}, impostami il viaggio.",
        "Mi stanno aspettando vicino a {D}; fammi arrivare laggiù.",
        "Voglio raggiungere la zona di {D}, non cerco un locale.",
        "Mi porti in zona {D} dove mi aspettano?",
        "Ho da fare nei pressi di {D}, andiamo lì.",
        "Per oggi il punto d'arrivo è la zona di {D}.",
        "Prima fermiamoci dalle parti di {W}, poi arriviamo a {D}.",
        "Ci aspettano in zona {W} per un saluto, poi andiamo a {D}.",
        "La meta è {D}; facciamo un salto nei dintorni di {W} prima.",
        "Passiamo dalle parti di {W} e alla fine raggiungiamo {D}.",
        "Non mi serve cercare un posto per mangiare: vai a {D} via {W}.",
        "Mi basta una tappa in zona {W}, poi continua verso {D}.",
        "Fermiamoci a salutare qualcuno vicino a {W}, poi dritti a {D}.",
        "A {D} ci aspetta un amico, prima attraversiamo {W}.",
        "Il punto di arrivo è {D}, non una ricerca nei dintorni.",
        "Devo raggiungere {D}, è il nome del posto.",
        "Portami fino a {D}, intendo proprio il passo o la località indicata.",
        "Come arrivo metti {D}; prima attraversiamo {W}.",
        "Arriviamo a {D} facendo prima tappa a {W} e poi a {Z}.",
        "Passa da {W}, quindi {Z}; come ultimo punto metti {D}.",
        "Mi accompagni nei pressi di {D}? Devo incontrare una persona.",
        "Non programmare soste per servizi, raggiungi {D}.",
        "Per arrivare a {D} facciamo una pausa a {W} per salutare un amico.",
        "L'appuntamento è nei dintorni di {D}, quella è la destinazione.",
        "Facciamo una deviazione in zona {W}, senza cercare nulla, e terminiamo a {D}.",
        "Prima una fermata nei pressi di {W}, poi il traguardo è {D}.",
        "Il viaggio finisce dalle parti di {D}, non voglio cercare servizi.",
        "La tappa è vicino a {W}, ma ci aspettano alla fine in zona {D}.",
    ]
    service=[
        # Explicit service anchor contrasted with the same geographical cues.
        "Per il viaggio a {D}, cerca {X} dalle parti di {S}.",
        "Ho bisogno di {X} in zona {S} mentre andiamo a {D}.",
        "Ci fermiamo nei dintorni di {S} per trovare {X}, poi arriviamo a {D}.",
        "Prima di raggiungere {D}, trovami {X} vicino a {S}.",
        "Mi serve {X} nei pressi di {S} sul tragitto verso {D}.",
        "In zona {S} vorrei cercare {X}; poi continua per {D}.",
        "La meta è {D}, ma per {X} cerca nelle vicinanze di {S}.",
        "Andiamo a {D} facendo una pausa in zona {S} per cercare {X}.",
        "Il posto dove cercare {X} è nei dintorni di {S}, la meta è {D}.",
        "Prima passiamo da {W}, poi a {D}; cerca {X} vicino a {S}.",
        "Verso {D} cerca {X} in zona {S}, senza cercare {Y}.",
        "Cerca {X} dalle parti di {S} durante il viaggio fino a {D}.",
        # Explicitly no service anchor: destination and waypoint remain active.
        "Ci aspettano in zona {D}; lungo il viaggio cerca {X}.",
        "Voglio arrivare dalle parti di {D}, trovami {X} lungo il tragitto.",
        "Passiamo in zona {W} e terminiamo a {D}; cerca {X} sulla strada.",
        "Ho un appuntamento vicino a {D}, lungo il percorso cerca {X}.",
        "Prima attraversiamo {W}, poi raggiungiamo {D}; cerca {X} lungo il viaggio.",
        "Ci vediamo nei dintorni di {D}; durante il viaggio trovami {X}.",
        "Facciamo tappa nei pressi di {W} e arriviamo a {D}; cerca {X} lungo il tragitto.",
        "Verso la zona di {D}, cerca {X} lungo la strada, non {Y}.",
        "Mi aspettano vicino a {D}; prima cerca {X} lungo il percorso.",
        "Lungo il viaggio cerca {X}, la destinazione è la zona di {D}.",
        "Passiamo da {W} e andiamo dalle parti di {D}; lungo il percorso cerca {X}.",
        "Mi serve {X} lungo il tragitto per arrivare nei dintorni di {D}.",
    ]
    return {"route": [(x,P) for x in route],
            "service": [(x,P+["POI_X","SERVICE_ALONG_ROUTE"]) for x in service]}

def eligible(row,name,user_keys):
    if row["group"]!="v7-train-"+name or normalized_key(row["text"]) in user_keys:
        return False
    tags=set(row["tags"])
    if name=="route":
        return tags==set(P)
    # Keep tourism, midpoint, special routing preferences and other modes.
    poi={t for t in tags if t.startswith("POI_")}
    return len(poi)==1 and tags==set(P)|poi|{"SERVICE_ALONG_ROUTE"}

def choose_removals(rows,name,n,user_keys,rng):
    # Within each family, remove the most repeated skeleton/tag/format first.
    # Preserve a template representative where possible.
    buckets=defaultdict(list)
    for row in rows:
        if eligible(row,name,user_keys):
            key=(skeleton(row),tuple(sorted(row["tags"])),row["format"])
            buckets[key].append(row)
    heap=[]
    for key in sorted(buckets):
        rng.shuffle(buckets[key])
        heap.append((-len(buckets[key]),key))
    heapq.heapify(heap)
    removed=[]
    while heap and len(removed)<n:
        _,key=heapq.heappop(heap)
        bucket=buckets[key]
        removed.append(bucket.pop())
        if bucket: heapq.heappush(heap,(-len(bucket),key))
    if len(removed)!=n:
        raise ValueError(f"Insufficient eligible {name} rows: {len(removed)}/{n}")
    return removed

def candidate(template,tags,rng,index):
    values,poi,_=sample_values(rng)
    # Regularly vary compound toponyms, without copying named regression cases.
    if index%3==0:
        values["D"]=rng.choice(COMPOUND)
        # Ensure distinct active entities, including service anchor.
        while values["D"] in (values["W"],values["Z"],values["Q"],values["R"],values["S"]):
            values["D"]=rng.choice(COMPOUND)
    if "{W}" in template and "{S}" in template:
        # V7 helper aliases W/S; separate them in multi-anchor requests.
        values["S"]=values["Q"]
    tags=["POI_"+poi if t=="POI_X" else t for t in tags]
    return render(template,values,tags,"candidate","candidate")

def build(source,out):
    source,out=source.resolve(),out.resolve()
    if source==out or out in source.parents or source in out.parents:
        raise ValueError("Use a separate V7.1 work directory")
    meta=json.loads((source/"metadata.json").read_text(encoding="utf-8"))
    audit0=json.loads((source/"corpus_audit.json").read_text(encoding="utf-8"))
    source_sha=sha(source/"dataset.jsonl")
    if meta.get("experiment")!="v7" or source_sha!=meta["dataset_sha256"] or source_sha!=audit0["dataset_sha256"]:
        raise ValueError("Expected the exact trained V7 dataset")
    src=read(source/"dataset.jsonl")
    train=[r for r in src if r["split"]=="train"]
    held=[r for r in src if r["split"]!="train"]
    novel=read(source/"novel.jsonl")
    stt=read(source/"stt.jsonl")
    if len(train)!=8000 or Counter(r["split"] for r in held)!={"validation":400,"regression":5} or len(novel)!=450 or len(stt)!=400:
        raise ValueError("Unexpected source counts")
    user_keys={normalized_key(r["text"]) for r in read(ROOT/"user_train_v51.jsonl")}
    hold=held+novel+stt+read(ROOT/"blind_v5.jsonl")+[r for r in read(ROOT/"dataset_v2.jsonl") if r["split"]!="train"]
    forbidden={normalized_key(r["text"]) for r in hold}
    # Also exclude ALL V7 train phrases (including removed ones).
    seen=forbidden|{normalized_key(r["text"]) for r in train}
    rng=random.Random(SEED)
    removed={name:choose_removals(train,name,n,user_keys,rng) for name,n in REPLACE.items()}
    removed_ids={r["id"] for rows in removed.values() for r in rows}
    kept=[r for r in train if r["id"] not in removed_ids]
    added=[]
    counts=Counter()
    for name,n in REPLACE.items():
        formats=[r["format"] for r in removed[name]]
        rng.shuffle(formats)
        variants=forms()[name]
        made=0
        def try_add(idx):
            nonlocal made
            template,tags=variants[idx]
            row=candidate(template,tags,rng,made)
            fmt=formats[made]
            if fmt=="stt": row=normalize_row(row)
            key=normalized_key(row["text"])
            if key in seen: return False
            seen.add(key)
            row.update(id=f"v71-train-{len(added)}",group=f"v7-train-{name}",
                       format=fmt,origin="v71-role-contrast")
            added.append(row)
            made+=1
            return True
        used,retired=fill_balanced(len(variants),n,try_add)
        if made!=n: raise RuntimeError(f"V7.1 {name}: {made}/{n}")
        counts.update({f"{name}/{i}":v for i,v in used.items()})
        print(f"V7.1 {name}: replaced {made}, templates {len(used)}/{len(variants)}, retired {len(retired)}",flush=True)
    rows=kept+added
    assert len(kept)==7520 and len(added)==480 and len(rows)==8000
    assert len({normalized_key(r["text"]) for r in rows})==8000
    assert not ({normalized_key(r["text"]) for r in rows}&forbidden)
    formats=Counter(r["format"] for r in rows)
    families=Counter(r["group"].removeprefix("v7-train-") for r in rows)
    assert formats=={"stt":4800,"natural":3200} and families==QUOTAS
    assert all((r["text"]==normalized_key(r["text"]))==(r["format"]=="stt") for r in rows)
    tags=Counter(t for r in rows for t in r["tags"])
    roles=Counter(e["role"] for r in rows for e in r["entities"])
    schema=json.loads((ROOT/"schema_v3.json").read_text(encoding="utf-8"))
    assert set(tags)==set(schema["tags"]) and set(roles)==set(schema["span_roles"])
    users=sum(normalized_key(r["text"]) in user_keys for r in rows)
    assert users==audit0["user_training_retained"]
    audit=dict(seed=SEED,train=8000,kept=len(kept),replaced=REPLACE,
               formats=dict(formats),family_counts=dict(families),
               template_counts=dict(counts),tag_counts=dict(tags),role_counts=dict(roles),
               added_role_counts=dict(Counter(e["role"] for r in added for e in r["entities"])),
               removed_role_counts=dict(Counter(e["role"] for rr in removed.values() for r in rr for e in r["entities"])),
               user_training_retained=users,source_sha256=source_sha,
               note="Role contrast experiment; held-out suites used only for exact collision screening. Novel already observed.")
    rng.shuffle(rows)
    out.mkdir(parents=True,exist_ok=True)
    with tempfile.TemporaryDirectory(dir=out) as tmp:
        temp=Path(tmp)
        dataset=temp/"dataset.jsonl"
        dataset.write_text("".join(json.dumps(r,ensure_ascii=False)+"\n" for r in rows+held),encoding="utf-8")
        assert validate(ROOT/"schema_v3.json",dataset)=={"train":8000,"validation":400,"regression":5}
        for name in ("novel.jsonl","stt.jsonl"):
            (temp/name).write_bytes((source/name).read_bytes())
        audit["dataset_sha256"]=sha(dataset)
        (temp/"corpus_audit.json").write_text(json.dumps(audit,ensure_ascii=False,indent=2)+"\n",encoding="utf-8")
        names=["dataset.jsonl","novel.jsonl","stt.jsonl","corpus_audit.json"]
        for name in names:
            if (out/name).exists() and sha(out/name)!=sha(temp/name):
                raise ValueError(f"Refusing to overwrite {out/name}; choose a new work directory")
        for name in names:
            if not (out/name).exists(): (temp/name).replace(out/name)
    print(json.dumps(audit,ensure_ascii=False),flush=True)

if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--source",type=Path,required=True)
    p.add_argument("--out",type=Path,required=True)
    a=p.parse_args()
    build(a.source,a.out)
