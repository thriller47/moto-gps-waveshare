#!/usr/bin/env python3
"""V7.2: preserve V7.1 role contrasts and improve semantic contrasts."""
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

SEED=4772
REPLACE={"preference":160,"service":200,"route":80,"reject":80,"address":80,"noaction":40}
FLEX=P[:-1]
WEATHER=P+["AVOID_BAD_WEATHER"]
ALONG=P+["POI_X","SERVICE_ALONG_ROUTE"]
MID=ALONG+["MIDPOINT"]

def forms():
    f=defaultdict(list)
    def add(family,tags,*texts):
        for text in texts:
            f[family].append((text,list(tags)))
    # Surface and weather: permission, avoidance and neutral comments.
    add("preference",FLEX,
        "Anche se trovo ghiaia, va bene il viaggio per {D}.",
        "Non è necessario restare sull'asfalto per raggiungere {D}.",
        "Verso {D} puoi includere delle carrarecce, non ho obiezioni.",
        "Per andare a {D} non escludere le strade senza asfalto.",
        "Se sulla via di {D} c'è un pezzo di terra battuta, non cambiare strada per quello.",
        "Non vorrei rinunciare alle strade bianche nel viaggio per {D}.",
        "A {D} possiamo arrivare anche attraverso un tratto di ghiaia.",
        "Lo sterrato non rappresenta un problema per raggiungere {D} via {W}.",
        "Per {D}, non limitarti alle strade asfaltate.",
        "Mi va bene passare su fondo non asfaltato per arrivare a {D}.")
    add("preference",P,
        "Se sulla via di {D} c'è terra battuta, scegli un'altra strada.",
        "Per arrivare a {D}, limitati alle strade asfaltate.",
        "Non includere le carrarecce nel viaggio per {D}.",
        "Verso {D} escludi i tratti senza asfalto.",
        "Anche se a {D} piove, non modificare l'itinerario per il tempo.",
        "Non occorre cercare un riparo, vai direttamente a {D}.",
        "Il meteo non deve influenzare il percorso fino a {D}.",
        "Per raggiungere {D}, niente deviazioni a causa delle nuvole.")
    add("preference",WEATHER,
        "Per il viaggio a {D} scegli la strada dove ci bagneremo meno.",
        "Andando a {D} cerchiamo di non prendere un acquazzone.",
        "Mi porti a {D} passando dove il tempo è migliore?",
        "Verso {D}, tienici lontani dai temporali se possibile.",
        "Adatta il tragitto per {D} alle zone senza precipitazioni.",
        "Se piove lungo la strada per {D}, preferisci un'altra via.",
        "Nel viaggio per {D} evita i tratti con brutto tempo, non cerco locali.",
        "Vorrei arrivare a {D} senza prendere acqua, scegli tu il percorso.")
    add("preference",FLEX+["AVOID_BAD_WEATHER"],
        "La ghiaia non è un problema, ma evita la pioggia fino a {D}.",
        "Per {D} puoi lasciare l'asfalto, purché aggiri i temporali.",
        "Non scartare i tratti sterrati per {D}; piuttosto evita il maltempo.")
    add("preference",P+["AVOID_HIGHWAYS"],
        "Per {D} resta sull'asfalto ma non imboccare l'autostrada.",
        "Evita sia i tratti sterrati sia i caselli fino a {D}.")
    # Explicit service, nearby vs en route, and midpoint vs named anchor.
    add("service",N+["POI_X"],
        "Qui vicino mi interessa {X}; {Y} non mi serve.",
        "Non cercare {Y}, ho bisogno di {X} in questa zona.",
        "Per adesso mi basta trovare {X}, niente {Y} nei paraggi.",
        "Fra {Y} e {X}, cerca qui soltanto {X}.",
        "Nei dintorni prova a trovare {X}, rinuncio a {Y}.",
        "In questo momento cerco {X}, non indicarmi {Y}.",
        "Preferisco {X}; smetti di cercare {Y} qui vicino.",
        "Mi occorre {X} nei paraggi, non lungo un itinerario.")
    add("service",ALONG,
        "In viaggio verso {D} trovami {X}, non {Y}.",
        "Arriviamo a {D}; se serve una pausa cerca {X} lungo la strada.",
        "Vorrei {X} mentre andiamo a {D}, senza un punto prestabilito.",
        "Durante il viaggio verso {D} cerca {X}, non necessariamente a metà.",
        "Scegli una sosta per {X} sul tragitto per {D}, dove conviene.",
        "Prima di arrivare a {D}, trova {X} in un punto qualsiasi del percorso.",
        "La pausa per {X} falla dalle parti di {S} mentre andiamo a {D}.",
        "Verso {D}, fissa la ricerca di {X} nei pressi di {S}.",
        "Arrivo a {D}; cerca {X} in zona {S}, non a metà tragitto.",
        "Non scegliere tu il punto della pausa: cerca {X} a {S} prima di {D}.",
        "A {S} voglio trovare {X}, poi raggiungiamo {D}.",
        "Portami a {D}, per la sosta con {X} scegli la zona di {S}.",
        "A {D} dopo aver cercato {X} nei dintorni di {S}.",
        "Trovami {X} nei pressi di {S}, quindi continua fino a {D}.")
    add("service",MID,
        "Per {D} cerca {X} esattamente quando saremo a metà tragitto.",
        "Vorrei trovare {X} al punto intermedio del viaggio per {D}.",
        "A metà della strada che porta a {D}, fermiamoci per {X}.",
        "Dividiamo il viaggio per {D} in due: cerca {X} nel mezzo.",
        "Mi serve {X} circa a metà percorso verso {D}, non in una città specifica.")
    add("service",P+["POI_RESTAURANT","SERVICE_ALONG_ROUTE","MIDPOINT"],
        "Andiamo a {D}, quando avremo fatto metà del percorso pranziamo.",
        "Per {D}, a metà del tragitto fermiamoci a cenare.",
        "A metà viaggio verso {D} vorrei mangiare qualcosa.")
    add("service",P+["POI_CAFE","SERVICE_ALONG_ROUTE"],
        "Prima di arrivare a {D}, prendiamo un espresso a {S}.",
        "Facciamo colazione a {S} prima di proseguire per {D}.",
        "Destinazione {D}, ci fermiamo per un cappuccino a {S}.")
    add("service",P+["POI_RESTAURANT","SERVICE_ALONG_ROUTE"],
        "Prima di {D} vorrei pranzare a {S}.",
        "Andiamo a {D} dopo aver trovato dove cenare in zona {S}.")
    add("service",N+["POI_FUEL"],
        "Sono quasi a secco, troviamo dove fare rifornimento, non dove mangiare.",
        "Mi serve fare il pieno qui vicino, non voglio un bar.",
        "Indica dove posso fare benzina nei paraggi, non un albergo.")
    add("service",N+["POI_HOTEL"],
        "Cerco dove pernottare qui vicino, non un posto per bere.",
        "Mi serve un letto per la notte nei dintorni, non un ristorante.")
    add("service",P+["TOURIST_ATTRAZIONE"],
        "Verso {D} mostrami qualche attrazione da visitare.",
        "In viaggio per {D} suggeriscimi attrazioni interessanti.",
        "Prima di arrivare a {D} vorrei vedere qualche attrazione turistica.")
    add("service",P+["TOURIST_PARCO"],
        "Fammi vedere i parchi lungo il viaggio fino a {D}.",
        "Verso {D} mi interessano i parchi, non i giardini.",
        "Andando a {D} vorrei visitare un parco pubblico.")
    add("service",P+["TOURIST_GIARDINO"],
        "Prima di {D} mostrami dei giardini da visitare.",
        "Verso {D} mi interessano i giardini, non i parchi.",
        "Durante il viaggio a {D} cerca un giardino botanico.")
    # Same discourse markers can retain or cancel a location.
    add("route",P,
        "Una breve deviazione per {W} mi va bene; raggiungiamo poi {D}.",
        "A {W} facciamo una visita, ma l'arrivo rimane {D}.",
        "Non cambiare la destinazione {D}; aggiungi solo una tappa a {W}.",
        "Mantieni {D} come meta e includi un passaggio da {W}.",
        "A {D} arriviamo più tardi, intanto facciamo tappa a {W}.",
        "Non andare subito a {D}, passa prima da {W}.",
        "L'arrivo è sempre {D}, nel mezzo vorrei vedere {W}.",
        "Anche {W} merita una visita prima di raggiungere {D}.",
        "Un giro a {W} non cambia il traguardo: {D}.",
        "Prima {W}, poi {Z}, infine raggiungiamo {D}.",
        "Nell'ordine attraversiamo {W} e {Z}, per arrivare a {D}.",
        "Fermata uno {W}, fermata due {Z}, arrivo {D}.",
        "Arriviamo al punto chiamato {D}.",
        "Il nome intero del posto da raggiungere è {D}.",
        "Accompagnami fino alla località {D}.",
        "Come destinazione imposta {D}, passando prima per {W}.")
    add("reject",P,
        "Non mi interessa visitare {R}; la meta rimane {D}.",
        "Ho rivalutato la gita a {R}, rinuncio e vado a {D}.",
        "La visita a {R} non ci sta più, raggiungiamo {D}.",
        "Togli la deviazione a {R} ma lascia l'arrivo a {D}.",
        "Non mettere {R} fra le tappe, scegli {W} prima di {D}.",
        "Mi sono ricreduto: non {R}, imposta {D} come meta.",
        "Cancella {R} dall'itinerario, non voglio cambiare l'arrivo {D}.",
        "Avevo in programma {R}, ho deciso di andare a {D} invece.",
        "Non passiamo più per {R}; facciamo visita a {W} e arriviamo a {D}.",
        "Scarto l'idea di {R}, confermo {D} come traguardo.",
        "La sosta a {R} la saltiamo, quella a {W} resta prima di {D}.",
        "Non voglio raggiungere {R}; scegli come destinazione {D}.")
    add("address",P,
        "Partiamo con la tappa {AW}, poi {Z}, e terminiamo in {AD}.",
        "Prima fermata {AW}, seconda fermata {Z}, punto finale {AD}.",
        "Attraversiamo {W}, poi {Z}, quindi andiamo all'indirizzo {AD}.",
        "Segna come tappe {W}, {Z}; destinazione {AD}.",
        "L'indirizzo finale è {AD}, dopo essere passati da {W} e {Z}.",
        "Passiamo prima in {AW} e successivamente a {Z}, meta {D}.",
        "Tappa uno {AW}, tappa due {Z}, ultima destinazione {D}.",
        "Portami al civico indicato da {AD}.",
        "La destinazione comprende tutto l'indirizzo {AD}.",
        "Il primo indirizzo è {AW}, il secondo è {AD} e lì finiamo.",
        "Fai tappa in {AW}, poi in {AD} termina il percorso.",
        "Ordine delle fermate: {AW}, {Z}, {Q}; arrivo {AD}.")
    add("noaction",["NO_ACTION"],
        "Che giornata gelida oggi dalle parti di {A}.",
        "A {A} ha piovuto tutto il giorno.",
        "Mi pare che faccia freddo anche a {A}.",
        "Hai sentito che tempo fa a {A}?",
        "Mi ricordo che a {A} c'era una bella strada bianca.",
        "A {A} ho già fatto il pieno.",
        "Ieri a {A} abbiamo mangiato benissimo.",
        "La strada per {A} mi piace, era solo un commento.",
        "Oggi c'è un vento tremendo.",
        "Che caldo insopportabile!",
        "Per ora non impostare niente.",
        "Ho già scelto dove mangiare.",
        "Non ti sto chiedendo indicazioni.",
        "La moto è già pronta per domani.",
        "Ho visto un bel parco ieri.",
        "Non serve trovare un distributore adesso.")
    return f

def eligible(row,name,user_keys):
    if (row["group"]!="v7-train-"+name or
        normalized_key(row["text"]) in user_keys or
        row["origin"]=="v71-role-contrast" or row["id"].startswith("v71-")):
        return False
    tags=set(row["tags"])
    # Preserve rare tourist categories, highway thresholds, loop data,
    # and all non-targeted routing preferences.
    if name=="preference":
        return tags in (set(P),set(FLEX),set(WEATHER),set(P)|{"AVOID_HIGHWAYS"})
    if name=="service":
        poi={t for t in tags if t.startswith("POI_")}
        return len(poi)==1 and (tags==set(N)|poi or
            tags==set(P)|poi|{"SERVICE_ALONG_ROUTE"} or
            tags==set(P)|poi|{"SERVICE_ALONG_ROUTE","MIDPOINT"})
    if name=="noaction": return tags=={"NO_ACTION"}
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
    if index%3==0:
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
        raise ValueError("Use a separate V7.2 work directory")
    meta=json.loads((source/"metadata.json").read_text(encoding="utf-8"))
    audit0=json.loads((source/"corpus_audit.json").read_text(encoding="utf-8"))
    source_sha=sha(source/"dataset.jsonl")
    if meta.get("experiment")!="v7.1" or source_sha!=meta["dataset_sha256"] or source_sha!=audit0["dataset_sha256"]:
        raise ValueError("Expected the exact trained V7.1 dataset")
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
    # Also exclude ALL V7.1 train phrases (including removed ones).
    seen=forbidden|{normalized_key(r["text"]) for r in train}
    rng=random.Random(SEED)
    removed={name:choose_removals(train,name,n,user_keys,rng) for name,n in REPLACE.items()}
    protected={r["id"] for r in train if r["origin"]=="v71-role-contrast"}
    assert len(protected)==480
    removed_ids={r["id"] for rows in removed.values() for r in rows}
    assert not protected & removed_ids
    kept=[r for r in train if r["id"] not in removed_ids]
    added=[]
    counts=Counter()
    retired_templates=[]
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
            row.update(id=f"v72-train-{len(added)}",group=f"v7-train-{name}",
                       format=fmt,origin="v72-semantic-contrast")
            added.append(row)
            made+=1
            return True
        used,retired=fill_balanced(len(variants),n,try_add)
        if made!=n: raise RuntimeError(f"V7.2 {name}: {made}/{n}")
        counts.update({f"{name}/{i}":v for i,v in used.items()})
        retired_templates.extend(f"{name}/{i}" for i in retired)
        print(f"V7.2 {name}: replaced {made}, templates {len(used)}/{len(variants)}, retired {len(retired)}",flush=True)
    rows=kept+added
    assert len(kept)==7360 and len(added)==640 and len(rows)==8000
    assert sum(r["id"] in protected for r in kept)==480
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
               formats=dict(formats),family_counts=dict(families),
               protected_v71=len(protected),template_counts=dict(counts),retired_templates=retired_templates,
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
