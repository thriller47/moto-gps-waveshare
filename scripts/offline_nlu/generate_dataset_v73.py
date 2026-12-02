#!/usr/bin/env python3
"""V7.3: 300 contrasts, protecting all V7.1/V7.2 rows."""
import argparse
from collections import Counter, defaultdict
import heapq
import json
from pathlib import Path
import random
import tempfile
from generate_dataset_v7 import (ROOT,P,N,QUOTAS,read,sha,skeleton,render,
                                 sample_values,fill_balanced)
from generate_dataset_v71 import COMPOUND
from stt_normalize import normalize_row,normalized_key
from validate_dataset import validate

SEED=4773
REPLACE={"preference":100,"service":140,"route":60}
SUBQUOTAS={"preference":100,"service_poi":80,"service_tourism":60,"route":60}
FLEX=P[:-1]

def forms():
    f=defaultdict(list)
    def add(family,tags,*texts):
        for text in texts:
            f[family].append((text,list(tags)))
    add("preference",FLEX,
        "Una strada bianca non mi dà fastidio durante il viaggio verso {D}.",
        "Non ho nulla contro i fondi in terra battuta per arrivare a {D}.",
        "Non scarto le vie sterrate se servono per raggiungere {D}.",
        "Non sarebbe un problema trovare dello sterrato andando a {D}.",
        "Verso {D} va bene anche la ghiaia, non evitarla per forza.",
        "Accetto pure qualche tratto senza asfalto nel percorso per {D}.",
        "Non mi oppongo alle strade di terra fino a {D}.",
        "Non è detto che dobbiamo stare sempre sull'asfalto per {D}.",
        "Per raggiungere {D}, non imporre il vincolo dell'asfalto.",
        "A {D} anche su fondo naturale, non ho niente in contrario.")
    add("preference",P,
        "Una strada bianca mi dà fastidio durante il viaggio verso {D}.",
        "Non voglio fondi in terra battuta per arrivare a {D}.",
        "Scarto le vie sterrate anche se servono per raggiungere {D}.",
        "Sarebbe un problema trovare dello sterrato andando a {D}.",
        "Verso {D} non va bene la ghiaia, evitala.",
        "Non accetto tratti senza asfalto nel percorso per {D}.",
        "Mi oppongo alle strade di terra fino a {D}.",
        "Dobbiamo stare sempre sull'asfalto per {D}.",
        "Per raggiungere {D}, imponi il vincolo dell'asfalto.",
        "A {D} soltanto su asfalto, niente fondo naturale.")
    add("service_poi",N+["POI_X"],
        "Se trovi {Y} non mi interessa, qui cerca piuttosto {X}.",
        "Il servizio che voglio nei paraggi è {X}; escludi {Y}.",
        "Mi interessa {X} in questa zona, rinuncio invece a {Y}.",
        "Per favore indicami {X} qui vicino, tralascia {Y}.",
        "Non confondere {X} con {Y}: nei dintorni voglio il primo.",
        "In zona trovami {X}; per {Y} ho già risolto.",
        "Vorrei {X} nei paraggi, non ho bisogno di {Y}.",
        "Lascia perdere la ricerca di {Y}, qui mi serve {X}.",
        "Mi serve {X} qui, non occorre cercare {Y}.",
        "Non è {Y} ciò che cerco nelle vicinanze, ma {X}.")
    add("service_poi",P+["POI_X","SERVICE_ALONG_ROUTE"],
        "Mentre andiamo a {D}, cerca {X} e non {Y}.",
        "Sul viaggio fino a {D} mi interessa trovare {X}, tralascia {Y}.",
        "Per {D}, cerca {X} lungo il tragitto; non ho bisogno di {Y}.",
        "La meta è {D}; lungo la via mi serve {X}, non {Y}.")
    add("service_poi",N+["POI_RESTAURANT"],
        "Ho fame, indicami un posto dove pranzare senza cercare una camera.",
        "Vorrei cenare qui vicino, non pernottare.",
        "Nei dintorni cerco dove mangiare un pasto, non dove dormire.")
    add("service_poi",N+["POI_HOTEL"],
        "Vorrei pernottare nei paraggi, non mangiare.",
        "Indicami dove passare la notte qui vicino, non dove pranzare.",
        "Mi serve un alloggio nei dintorni, non una trattoria.")
    add("service_poi",N+["POI_FUEL"],
        "Qui vicino devo rifornire la moto, non prendere un espresso.",
        "Il serbatoio è vuoto, cerca una pompa nei paraggi, non un locale.",
        "Mi occorre carburante in zona, non un posto per cenare.")
    add("service_poi",N+["POI_CAFE"],
        "Mi fermerei per un espresso qui vicino, non per un pasto completo.",
        "Nei paraggi voglio fare colazione, non cercare un albergo.")
    add("service_poi",N+["POI_BAR"],
        "Mi trovi un locale per bere qualcosa qui vicino, non per dormire?",
        "Per un aperitivo cerco un bar in zona, non un distributore.")
    add("service_tourism",P+["TOURIST_PARCO"],
        "Nel viaggio per {D} suggerisci dei parchi, senza includere i giardini.",
        "Prima di {D} vorrei visitare un parco pubblico e non un giardino.",
        "Mostrami i parchi da vedere mentre raggiungo {D}.",
        "Verso {D} sono interessato alle aree verdi classificate come parchi.",
        "Per il tragitto a {D}, cerca parchi da visitare, niente giardini botanici.",
        "In viaggio verso {D} mi interessa vedere un parco, non un giardino.")
    add("service_tourism",P+["TOURIST_GIARDINO"],
        "Nel viaggio per {D} suggerisci dei giardini, senza includere i parchi.",
        "Prima di {D} vorrei visitare un giardino pubblico e non un parco.",
        "Mostrami i giardini da vedere mentre raggiungo {D}.",
        "Verso {D} sono interessato alle aree verdi classificate come giardini.",
        "Per il tragitto a {D}, cerca giardini botanici da visitare, niente parchi.",
        "In viaggio verso {D} mi interessa vedere un giardino, non un parco.")
    add("route",P,
        "Prima raggiungiamo {W}; la meta dopo quella fermata sarà {D}.",
        "A {D} arriveremo più avanti, adesso passiamo per {W}.",
        "La destinazione è {D}; non andarci direttamente, passa da {W}.",
        "Prima di finire a {D}, attraversiamo nell'ordine {W} e {Z}.",
        "Fammi un itinerario con due tappe distinte, {W} e {Z}, fino a {D}.",
        "Passa da {W}, poi fai tappa a {Z}, e termina a {D}.",
        "Come destinazione scegli il luogo denominato {D}.",
        "La località esatta che voglio raggiungere è {D}.",
        "Mi accompagni fino a {D}, senza abbreviare il nome?",
        "Portami al luogo chiamato {D}.",
        "Voglio raggiungere {D} passando per {W}.",
        "Prendiamo la strada per {D} via {W}.")
    return f

def eligible(row,name,user_keys):
    if (row["group"]!="v7-train-"+name or
        normalized_key(row["text"]) in user_keys or
        row["origin"] not in {"replay","contrastive"}):
        return False
    tags=set(row["tags"])
    if name=="preference":
        return tags in (set(P),set(FLEX))
    if name=="service":
        poi={t for t in tags if t.startswith("POI_")}
        return len(poi)==1 and (tags==set(N)|poi or
            tags==set(P)|poi|{"SERVICE_ALONG_ROUTE"} or
            tags==set(P)|poi|{"SERVICE_ALONG_ROUTE","MIDPOINT"})
    return tags==set(P)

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
    values,poi,tourist=sample_values(rng)
    if index%3==0 or any(x in template for x in ("denominato","località esatta","abbreviare","chiamato")):
        # Unseen compound-name examples; no regression sentence copied.
        values["D"]=rng.choice(COMPOUND)
        while values["D"] in (values["W"],values["Z"],values["Q"],values["R"],values["S"]):
            values["D"]=rng.choice(COMPOUND)
    if "{W}" in template and "{S}" in template: values["S"]=values["Q"]
    tags=["POI_"+poi if t=="POI_X" else "TOURIST_"+tourist if t=="TOURIST_X" else t for t in tags]
    return render(template,values,tags,"candidate","candidate")

def build(source,out):
    source,out=source.resolve(),out.resolve()
    if source==out or out in source.parents or source in out.parents:
        raise ValueError("Use a separate V7.3 work directory")
    meta=json.loads((source/"metadata.json").read_text(encoding="utf-8"))
    audit0=json.loads((source/"corpus_audit.json").read_text(encoding="utf-8"))
    source_sha=sha(source/"dataset.jsonl")
    if meta.get("experiment")!="v7.2" or source_sha!=meta["dataset_sha256"] or source_sha!=audit0["dataset_sha256"]:
        raise ValueError("Expected the exact trained V7.2 dataset")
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
    # Also exclude ALL V7.2 train phrases (including removed ones).
    seen=forbidden|{normalized_key(r["text"]) for r in train}
    rng=random.Random(SEED)
    removed={name:choose_removals(train,name,n,user_keys,rng) for name,n in REPLACE.items()}
    protected={r["id"] for r in train if r["origin"] in {"v71-role-contrast","v72-semantic-contrast"}}
    assert len(protected)==1120
    removed_ids={r["id"] for rows in removed.values() for r in rows}
    assert not protected & removed_ids
    kept=[r for r in train if r["id"] not in removed_ids]
    added=[]
    counts=Counter()
    retired_templates=[]
    family_formats={name:[r["format"] for r in rr] for name,rr in removed.items()}
    for fmts in family_formats.values(): rng.shuffle(fmts)
    for sub,n in SUBQUOTAS.items():
        name="service" if sub.startswith("service_") else sub
        formats=family_formats[name][:n]
        del family_formats[name][:n]
        assert len(formats)==n
        variants=forms()[sub]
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
            row.update(id=f"v73-train-{len(added)}",group=f"v7-train-{name}",
                       format=fmt,origin="v73-semantic-contrast")
            added.append(row)
            made+=1
            return True
        used,retired=fill_balanced(len(variants),n,try_add)
        if made!=n: raise RuntimeError(f"V7.3 {sub}: {made}/{n}")
        counts.update({f"{sub}/{i}":v for i,v in used.items()})
        retired_templates.extend(f"{sub}/{i}" for i in retired)
        print(f"V7.3 {sub}: replaced {made}, templates {len(used)}/{len(variants)}, retired {len(retired)}",flush=True)
    rows=kept+added
    assert len(kept)==7700 and len(added)==300 and len(rows)==8000
    assert sum(r["id"] in protected for r in kept)==1120
    assert len({r["id"] for r in rows})==8000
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
               formats=dict(formats),family_counts=dict(families),subquotas=SUBQUOTAS,
               protected_prior=len(protected),template_counts=dict(counts),retired_templates=retired_templates,
               tag_counts=dict(tags),role_counts=dict(roles),
               added_role_counts=dict(Counter(e["role"] for r in added for e in r["entities"])),
               removed_role_counts=dict(Counter(e["role"] for rr in removed.values() for r in rr for e in r["entities"])),
               user_training_retained=users,source_sha256=source_sha,
               note="Diagnostic semantic contrast experiment. Held-out rows unchanged and exact collision screened; novel is not independent.")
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
