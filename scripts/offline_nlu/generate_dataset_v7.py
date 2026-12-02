#!/usr/bin/env python3
"""V7: smaller, mixed-format replay plus contrastive templates. No test tuning."""
import argparse
from collections import Counter, defaultdict, deque
import hashlib
import json
from pathlib import Path
import random
import re
import tempfile

from generate_dataset_v4 import build as build_v4
from stt_normalize import normalize_row, normalized_key, signature
from validate_dataset import validate

ROOT=Path(__file__).resolve().parent
SEED=4707
QUOTAS={"route":2000,"reject":1500,"address":1200,"preference":1100,
        "service":1000,"noaction":700,"loop":500}
P=["POINT_TO_POINT","CURVY_LOW","ASPHALT_ONLY"]
N=["NEARBY_SERVICE","CURVY_LOW","ASPHALT_ONLY"]
L=["ROUND_TRIP","CURVY_MEDIUM","ASPHALT_ONLY"]
CITIES="""Cuneo|Alba|Bra|Fossano|Mondovì|Saluzzo|Dronero|Boves|Savigliano|Racconigi|Caraglio|Peveragno|Bastia Mondovì|Magliano Alpi|Santo Stefano Belbo|Borgo San Dalmazzo|San Michele Mondovì|Limone Piemonte|Colle di Tenda|Passo del Faiallo|Lago di Viverone|Ponte di Legno|Passo di Giau|Colle del Lys|Saint-Raphaël|Finale Ligure|Ventimiglia|Savona|Genova|Narni|Fermo|Prato|Nove|Ora|Chiusa|Ala|Potenza|La Spezia|Vasto|Bastardo|Paperino|Strada in Chianti|Cava de' Tirreni|San Giorgio a Cremano|Pinerolo|Susa|Acqui Terme|Ceva|Sampeyre|Entracque|Nizza Monferrato|Torino|Asti|Ivrea|Chivasso|Rivoli|Chieri|Busca|Garessio|Ormea|Cortemilia|Dogliani|Cherasco|Sommariva del Bosco|Bagnasco|Roburent|Vicoforte|Castelnuovo Don Bosco|Sant'Anna di Vinadio|Colle della Maddalena|Passo del Turchino|Sestri Levante|Rapallo|Camogli|Recco|Varazze|Spotorno|Noli|Albenga|Andora|Diano Marina|Bordighera|Sanremo|Imperia|Ovada|Gavi|Tortona|Novi Ligure|Bubbio|Canelli|Costigliole d'Asti|Moncalvo|Cocconato|Montà|Govone|Neive|Barbaresco|Barolo|La Morra|Monforte d'Alba|Serralunga d'Alba|L'Aquila|Bologna|Modena|Mantova|Verona|Brescia|Desenzano|Ravenna|Trento|Bolzano|Merano|Bressanone|Pavia|Lodi|Como|Lecco|Bellagio|Sondrio|Tirano|Edolo|Clusone|Bergamo|Bormio|Livigno|Sestriere|Oulx|Bardonecchia|Briançon|Barcelonnette|Gap|Mentone|Nizza""".split("|")
SERVICES=[("un bar","BAR"),("un hotel","HOTEL"),("un ristorante","RESTAURANT"),
          ("un distributore","FUEL"),("un caffè","CAFE"),("un posto per bere","BAR"),
          ("una camera","HOTEL"),("una trattoria","RESTAURANT"),("una pompa di benzina","FUEL"),
          ("un posto per colazione","CAFE")]
TOURISM=[("un belvedere","BELVEDERE"),("una vetta","VETTA"),("una cascata","CASCATA"),
         ("un castello","CASTELLO"),("un lago","LAGO"),("una spiaggia","SPIAGGIA"),
         ("delle terme naturali","TERME_NATURALI"),("delle rovine","ROVINE"),
         ("un sito archeologico","ARCHEOLOGIA"),("un monumento","MONUMENTO"),
         ("un museo","MUSEO"),("un parco","PARCO"),("un giardino","GIARDINO"),
         ("una riserva","RISERVA"),("un'attrazione","ATTRAZIONE")]
DURATIONS=["45 minuti","due ore","un'ora e mezza","90 minuti","tre ore","mezz'ora","120 minuti","un quarto d'ora"] + [f"{n} minuti" for n in range(20,181,5) if n not in (45,90,120)]
STREETS=["via Roma","via della Pace","via XX Settembre","piazza Garibaldi","corso Italia",
         "via del Ponte","via dei Mille","viale della Libertà","vicolo del Forno","via delle Acacie"]

def read(path):
    return [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines()]

def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()

def family(row):
    tags=set(row["tags"])
    es=row["entities"]
    if "NO_ACTION" in tags: return "noaction"
    if any(e["role"]=="REJECTED_LOCATION" for e in es): return "reject"
    if any(re.match(r"(?i)(via|viale|piazza|corso|vicolo|largo|strada)\s",e["text"]) for e in es): return "address"
    if "ROUND_TRIP" in tags or any(e["role"]=="DURATION" for e in es): return "loop"
    if any(t.startswith(("POI_","TOURIST_")) for t in tags): return "service"
    if ("ASPHALT_ONLY" not in tags or tags.intersection({"AVOID_HIGHWAYS","AVOID_BAD_WEATHER","PREFER_HAIRPINS","CURVY_MEDIUM","CURVY_HIGH"})):
        return "preference"
    return "route"

def skeleton(row):
    """Mask labeled entities and known unlabelled place mentions for diversity."""
    text=row["text"]
    for e in reversed(row["entities"]):
        text=text[:e["start"]]+" "+e["role"]+" "+text[e["end"]:]
    text=normalized_key(text)
    if "NO_ACTION" in row["tags"]:
        for name in sorted(CITIES,key=len,reverse=True):
            text=re.sub(r"(?<!\w)"+re.escape(normalized_key(name))+r"(?!\w)"," location ",text)
    text=re.sub(r"^(?:(?:senti|allora|per favore|ehi|oh|dai)\s+)+","",text)
    return " ".join(text.split())

def round_robin(rows,rng):
    buckets=defaultdict(list)
    for row in rows:
        buckets[(skeleton(row),tuple(sorted(row["tags"])))].append(row)
    keys=sorted(buckets)
    rng.shuffle(keys)
    for k in keys: rng.shuffle(buckets[k])
    active=deque(keys)
    while active:
        k=active.popleft()
        yield buckets[k].pop()
        if buckets[k]: active.append(k)

def fill_balanced(size,target,try_add,max_misses=256):
    """Rotate even on rejected candidates; retire locally saturated templates."""
    active=deque(range(size))
    counts=Counter()
    misses=Counter()
    retired=[]
    made=0
    while active and made<target:
        idx=active.popleft()
        if try_add(idx):
            counts[idx]+=1
            misses[idx]=0
            made+=1
        else:
            misses[idx]+=1
        if misses[idx]>=max_misses:
            retired.append(idx)
        else:
            active.append(idx)
    return counts,retired

def render(template,values,tags,id,group):
    roles={"D":"DESTINATION","W":"WAYPOINT","Z":"WAYPOINT","Q":"WAYPOINT",
           "R":"REJECTED_LOCATION","S":"STOP_LOCATION","T":"DURATION",
           "AD":"DESTINATION","AW":"WAYPOINT","AR":"REJECTED_LOCATION"}
    text=""; spans=[]
    for part in re.split(r"(\{[A-Z]+\})",template):
        if part.startswith("{") and part.endswith("}"):
            key=part[1:-1]
            value=values[key]
            if key in roles:
                spans.append(dict(role=roles[key],start=len(text),end=len(text)+len(value),text=value))
            text+=value
        else: text+=part
    return dict(id=id,group=group,split="train",text=text,tags=list(tags),entities=spans)

def forms():
    """Each form carries explicit gold tags; paired contrasts share wording."""
    f=defaultdict(list)
    def add(family,tags,*texts):
        for text in texts: f[family].append((text,list(tags)))
    add("route",P,
        "Mi dai la strada per {D}?", "Il posto in cui devo arrivare è {D}.",
        "Ho un impegno a {D}; accompagnami lì.", "Punta il navigatore su {D}, grazie.",
        "Prendiamo la direzione di {D}, da qui.", "Mi calcoli come raggiungere {D}?",
        "Oggi ho deciso di andare fino a {D}.", "Voglio essere a {D} prima di sera.",
        "A {D} ci arrivo dopo essere passato da {W}.",
        "La meta è {D}; prima però tocca {W}.",
        "Non ancora a {D}: facciamo prima tappa a {W}.",
        "Facciamo visita a {W}, poi andiamo fino a {D}.",
        "Da qui a {D}, con una deviazione per {W}.",
        "Vorrei arrivare a {D} soltanto dopo {W} e {Z}.",
        "Fai passare il percorso da {W}, quindi {Z}, e termina a {D}.",
        "Prima {W}, seconda tappa {Z}, punto d'arrivo {D}.",
        "In ordine: {W}, ultima fermata {D}.",
        "In ordine: {W}, {Z}, {Q}, ultima fermata {D}.",
        "Tappa iniziale {W}, poi {Z}; destinazione definitiva {D}.",
        "Passiamo nell'ordine da {W} e {Z}; chiudiamo il viaggio a {D}.",
        "Voglio finire a {D}, ma solo dopo aver visitato {W}.",
        "Raggiungi {D} facendo una deviazione per {W} prima di {Z}.",
        "Non è una sosta per mangiare: passa da {W} e vai a {D}.",
        "Facciamo prima un giro a {W}, senza rientrare, e poi raggiungiamo {D}.")
    add("reject",P,
        "{R} era un'idea, adesso ho deciso per {D}.",
        "Avevo pensato di fermarmi a {R}; cancellalo e portami a {D}.",
        "Lascia fuori {R} dal viaggio fino a {D}.",
        "A {R} no, a {D} sì: fammi il percorso.",
        "Il viaggio non finisce a {R}, bensì a {D}.",
        "Ho rinunciato a {R}, l'arrivo che voglio è {D}.",
        "Scegli {D} come arrivo, non {R}.",
        "Scusa, ho detto {R} per errore; intendevo {D}.",
        "Non includere {R}, però passa da {W} e finisci a {D}.",
        "Vorrei fare {W} prima di {D}; salta invece {R}.",
        "Anziché deviare per {R}, deviamo per {W} e arriviamo a {D}.",
        "Non è {R} che voglio raggiungere: è {D}.",
        "Per {D}, lascia perdere la deviazione a {R}.",
        "Non voglio andare a {R} oggi; destinazione {D}.",
        "Andiamo a {D} ma togli {R} dalle fermate.",
        "Prima avevo scelto {R}; ora come traguardo metti {D}.",
        "La città da escludere è {R}, quella da raggiungere è {D}.",
        "Non fare tappa a {R}; mi basta {W} prima di arrivare a {D}.",
        "Non fare tappa a {R}; vai dritto a {D}.",
        "Raggiungi {D} e passa da {W}, ma non fermarti a {R}.")
    add("address",P,
        "L'indirizzo di arrivo è {AD}.",
        "Fammi arrivare davanti al portone di {AD}.",
        "Metti sul navigatore {AD}, quello è l'indirizzo intero.",
        "Prima devo passare in {AW}; poi arrivo in {AD}.",
        "Il viaggio termina in {AD}, dopo la fermata in {AW}.",
        "La prima tappa è {AW}, la seconda è {Z}, l'arrivo è {AD}.",
        "In ordine: {AW}, poi {Z}, ultima fermata {AD}.",
        "In ordine: {AW}, ultima fermata {AD}.",
        "Vado a {AD} passando da {W}.",
        "Voglio finire a {D}, prima però fermiamoci in {AW}.",
        "Fai una sosta in {AW} e poi continua fino a {AD}.",
        "Mi porti a {AD} senza altre tappe?",
        "Destinazione finale {AD}; fermata precedente {AW}.",
        "Per raggiungere {AD}, aggiungi {AW} come tappa.",
        "Prima {AW}, dopo {Z}, alla fine del giro {AD}.",
        "Ci vediamo in {AD}; fai prima una deviazione a {W}.")
    add("address",P,"Non andare in {AR}, l'indirizzo giusto è {AD}.",
        "Avevo indicato {AR}; invece raggiungi {AD}.")
    add("preference",P,
        "Per {D} voglio evitare lo sterrato.",
        "Non mi va di uscire dall'asfalto andando a {D}.",
        "Fino a {D}, non preoccuparti del meteo.",
        "Se piove pazienza, voglio arrivare a {D}.",
        "Non serve evitare l'autostrada per raggiungere {D}.",
        "Non mi interessa aggirare il maltempo sulla strada per {D}.",
        "Preferisco l'asfalto andando verso {D} via {W}.",
        "Per {D} non voglio un percorso troppo tortuoso.")
    add("preference",P[:-1],
        "Per {D} non voglio evitare lo sterrato.",
        "Non mi disturba uscire dall'asfalto andando a {D}.",
        "Mi sta bene un tratto di ghiaia fino a {D}.",
        "Raggiungi {D} anche su una strada non asfaltata.",
        "Non ho problemi con le strade bianche per {D} via {W}.",
        "Non sono contrario a qualche chilometro di sterrato fino a {D}.")
    add("preference",P+["AVOID_BAD_WEATHER"],
        "Per {D} voglio evitare la pioggia.",
        "Non mi va di prendere acqua andando verso {D}.",
        "Scegli per {D} un itinerario che aggiri il maltempo.",
        "Se c'è un modo per raggiungere {D} senza bagnarci, scegli quello.")
    add("preference",P+["AVOID_HIGHWAYS"],
        "Per {D} voglio evitare l'autostrada.",
        "Mi porti a {D} senza entrare in autostrada?",
        "Niente caselli autostradali per il viaggio fino a {D}.")
    add("preference",P[:-1]+["AVOID_HIGHWAYS"],
        "Lo sterrato mi va bene ma niente autostrada verso {D}.")
    add("preference",["POINT_TO_POINT","CURVY_HIGH","ASPHALT_ONLY"],
        "Per {D} fammi fare curve su curve.", "Voglio un percorso molto tortuoso fino a {D}.")
    add("preference",["POINT_TO_POINT","CURVY_MEDIUM","ASPHALT_ONLY"],
        "Fino a {D} fammi fare qualche bella curva.", "Per {D} scegli curve moderate.")
    add("preference",["POINT_TO_POINT","CURVY_HIGH","ASPHALT_ONLY","PREFER_HAIRPINS"],
        "Verso {D} cerco tanti tornanti e curve.", "Per raggiungere {D} scegli le strade piene di tornanti.")
    add("preference",P+["AVOID_HIGHWAYS","HIGHWAY_THRESHOLD"],
        "Per {D} prendi l'autostrada soltanto se guadagno almeno {T}.",
        "Evita l'autostrada verso {D}, a meno che risparmi {T}.")
    # Service templates use explicit placeholders for accepted/denied POI.
    add("service",N+["POI_X"],
        "Mi trovi {X} non troppo lontano?",
        "Qui attorno cerco {X}, non {Y}.",
        "Non mi occorre {Y}; qui nei paraggi vorrei {X}.",
        "Lascia stare {Y}, cerca invece {X} nelle vicinanze.",
        "Quello che voglio trovare vicino a noi è {X}, non {Y}.",
        "C'è {X} nelle vicinanze? Non cercare {Y}.")
    add("service",P+["POI_X","SERVICE_ALONG_ROUTE"],
        "Andando a {D} cerchiamo {X}, non {Y}.",
        "Durante il tragitto per {D} vorrei fermarmi a cercare {X}.",
        "A metà no, cerca {X} lungo il percorso fino a {D}.",
        "Prima di {D}, in zona {S} trovami {X}.",
        "Per il viaggio a {D}, cerca {X} quando saremo dalle parti di {S}.",
        "Cerco {X} nei pressi di {S} sulla strada per {D}.",
        "A {S} fermiamoci per trovare {X}, poi continua fino a {D}.",
        "La meta resta {D}; la pausa per {X} la facciamo in zona {S}.",
        "Passiamo da {W} prima di {D} e lungo la strada cerchiamo {X}.")
    add("service",P+["POI_X","SERVICE_ALONG_ROUTE","MIDPOINT"],
        "A metà del viaggio per {D}, cerca {X}.",
        "Quando saremo circa a metà strada verso {D}, mi serve {X}.",
        "Per andare a {D} organizza una pausa a metà percorso per {X}.")
    add("service",P+["TOURIST_X"],
        "Nel viaggio fino a {D} vorrei visitare {U}.",
        "Tra qui e {D}, fammi vedere {U}.",
        "Andando a {D} suggeriscimi {U} da vedere.",
        "Prima di raggiungere {D} mi interessa scoprire {U}.",
        "Via {W} fino a {D}, includendo {U} da visitare.")
    add("noaction",["NO_ACTION"],
        "Non calcolare un percorso: parlavo soltanto di {A}.",
        "Mi ricordi quel viaggio che abbiamo fatto a {A}?",
        "A {A} abita mio cugino, oggi non ci vado.",
        "Non avviare il navigatore per {A}, non è una richiesta di viaggio.",
        "Non ho bisogno di un percorso per {A}.",
        "Mi hanno detto che {A} è bella, ma non voglio andarci.",
        "Ho già trovato {X} a {A}, grazie.",
        "Non mi cercare {X}, ho già risolto a {A}.",
        "Non fare niente, stavo solo raccontando della gita a {A}.",
        "Oggi il viaggio per {A} è annullato.",
        "Non serve che mi porti a {A}, rimango dove sono.",
        "Pensavo a {A} e {B}, però non impostare nulla.",
        "Ho visto un documentario su {A}, non cercare un itinerario.",
        "Nessun percorso per ora, magari domani andrò a {A}.",
        "Annulla la richiesta per {A}, non scegliere un'altra meta.",
        "Ho mangiato a {A} ieri; non cercare ristoranti.",
        "Ti sto dicendo che a {A} piove, non ti sto chiedendo un percorso.",
        "Non devo raggiungere {A}, era soltanto un esempio.")
    add("loop",L,
        "Mi fai fare un giro di {T} tornando da dove siamo partiti?",
        "Torna qui dopo {T}, passando da {W}.",
        "Organizza un anello di {T}, facendo prima {W} e poi {Z}.",
        "Non voglio una meta diversa: rientriamo qui dopo {T}.",
        "Facciamo un giro di {T}, partenza e arrivo coincidono.",
        "Dopo {W} e {Z} riporta la moto al punto di partenza entro {T}.",
        "Passiamo da {W} e ritorniamo qui in {T}.",
        "Giro ad anello con tappa a {W}, senza una destinazione diversa.")
    add("loop",L+["AVOID_HIGHWAYS"],
        "Rientriamo qui entro {T}, via {W}, niente autostrada.")
    add("loop",L+["AVOID_BAD_WEATHER"],
        "Facciamo un anello di {T} e scegli strade al riparo dalla pioggia.")
    add("loop",["ROUND_TRIP","CURVY_HIGH","ASPHALT_ONLY","PREFER_HAIRPINS"],
        "Anello di {T}, tanti tornanti, ritorno qui via {W}.")
    add("loop",L+["POI_X","SERVICE_ALONG_ROUTE"],
        "Giro di {T} con ritorno qui, cerca {X} in zona {S}.",
        "Facciamo un anello di {T}; in zona {S} fermiamoci per {X}.")
    return f

def sample_values(rng):
    a,b,c,d,e=rng.sample(CITIES,5)
    x,y=rng.sample(SERVICES,2)
    while x[1]==y[1]: y=rng.choice(SERVICES)
    u,t=rng.choice(TOURISM)
    def address(city):
        return rng.choice(STREETS)+rng.choice([" 12, "," 8/A, "," 7 bis "," 23 "," 5/B "," "])+city
    return dict(D=a,W=b,Z=c,Q=d,R=e,S=b,A=a,B=b,T=rng.choice(DURATIONS),
                AD=address(a),AW=address(b),AR=address(e),X=x[0],Y=y[0],U=u),x[1],t

def build(source,out):
    source,out=source.resolve(),out.resolve()
    if source==out or out in source.parents or source in out.parents:
        raise ValueError("Use a separate V7 work directory")
    meta=json.loads((source/"metadata.json").read_text(encoding="utf-8"))
    if meta.get("experiment")!="v6" or sha(source/"dataset.jsonl")!=meta["dataset_sha256"]:
        raise ValueError("Expected the exact trained V6 dataset")
    src=read(source/"dataset.jsonl")
    held=[r for r in src if r["split"]!="train"]
    novel=read(source/"novel.jsonl")
    stt=read(source/"stt.jsonl")
    blind=read(ROOT/"blind_v5.jsonl")
    v2hold=[r for r in read(ROOT/"dataset_v2.jsonl") if r["split"]!="train"]
    forbidden={normalized_key(r["text"]) for r in held+novel+stt+blind+v2hold}
    source_train=[r for r in src if r["split"]=="train"]
    if len(source_train)!=15000 or Counter(r["split"] for r in held)!={"validation":400,"regression":5} or len(novel)!=450 or len(stt)!=400:
        raise ValueError("Unexpected V6 counts")
    # Recover original punctuation only from actual matching V4/user rows.
    with tempfile.TemporaryDirectory() as tmp:
        path=Path(tmp)/"v4.jsonl"
        build_v4(path)
        originals=[r for r in read(path) if r["split"]=="train"]+read(ROOT/"user_train_v51.jsonl")
    raw_by_key={}
    ambiguous=set()
    for r in originals:
        n=normalize_row(r); k=n["text"]
        if k in raw_by_key and signature(normalize_row(raw_by_key[k]))!=signature(n):
            ambiguous.add(k)
        else: raw_by_key[k]=r
    for k in ambiguous: raw_by_key.pop(k,None)
    rng=random.Random(SEED)
    by_family=defaultdict(list)
    for r in source_train:
        if normalized_key(r["text"]) not in forbidden:
            by_family[family(r)].append(r)
    # Force retention of user training examples if present in V6 (not held-out).
    user_keys={normalized_key(r["text"]) for r in read(ROOT/"user_train_v51.jsonl")}
    selected=[]
    for name,n in QUOTAS.items():
        candidates=by_family[name]
        priority=[r for r in candidates if normalized_key(r["text"]) in user_keys]
        others=[r for r in candidates if normalized_key(r["text"]) not in user_keys]
        if len(priority)>n//2: raise ValueError("Too many priority rows")
        chosen=priority+list(round_robin(others,rng))[:n//2-len(priority)]
        if len(chosen)!=n//2: raise ValueError(f"Insufficient replay coverage {name}: {len(chosen)}/{n//2}")
        selected.extend((name,r) for r in chosen)
    # Choose natural replay from real originals with exactly matching normalized annotation.
    natural_candidates=[]
    for i,(name,r) in enumerate(selected):
        raw=raw_by_key.get(normalized_key(r["text"]))
        if raw and raw["text"]!=r["text"] and signature(normalize_row(raw))==signature(r):
            natural_candidates.append(i)
    rng.shuffle(natural_candidates)
    natural_idx=set(natural_candidates[:1600])
    rows=[]
    seen=set(forbidden)
    formats=Counter()
    family_counts=Counter()
    def append(row,name,fmt,origin):
        k=normalized_key(row["text"])
        if k in seen: return False
        seen.add(k)
        row=dict(row,id=f"v7-train-{len(rows)}",group=f"v7-train-{name}",
                 split="train",format=fmt,origin=origin)
        rows.append(row); formats[fmt]+=1; family_counts[name]+=1
        return True
    for i,(name,r) in enumerate(selected):
        natural=i in natural_idx
        raw=raw_by_key[normalized_key(r["text"])] if natural else r
        if not append(raw,name,"natural" if natural else "stt","replay"):
            raise ValueError("Duplicate replay row")
    new_count=4000
    natural_needed=3200-formats["natural"]
    if not 0<=natural_needed<=new_count: raise ValueError("Impossible format quota")
    new_formats=["natural"]*natural_needed+["stt"]*(new_count-natural_needed)
    rng.shuffle(new_formats)
    templates=forms()
    template_counts=Counter()
    retired_templates=[]
    for name,n in QUOTAS.items():
        variants=templates[name]
        def try_add(idx):
            template,tags=variants[idx]
            values,poi,tourist=sample_values(rng)
            tags=[("POI_"+poi if t=="POI_X" else "TOURIST_"+tourist if t=="TOURIST_X" else t) for t in tags]
            row=render(template,values,tags,"candidate","candidate")
            fmt=new_formats[formats["natural"]+formats["stt"]-len(selected)]
            if fmt=="stt": row=normalize_row(row)
            return append(row,name,fmt,"contrastive")
        counts,retired=fill_balanced(len(variants),n//2,try_add)
        template_counts.update({f"{name}/{idx}":count for idx,count in counts.items()})
        retired_templates.extend(f"{name}/{idx}" for idx in retired)
        made=sum(counts.values())
        print(f"V7 {name}: new={made}/{n//2}, used_templates={len(counts)}/{len(variants)}, saturated={len(retired)}",flush=True)
        if made!=n//2:
            raise RuntimeError(f"Exhausted family {name}: {made}/{n//2}; all active templates saturated")
    assert family_counts==QUOTAS and formats=={"stt":4800,"natural":3200}
    assert len(rows)==8000 and len({normalized_key(r["text"]) for r in rows})==8000
    assert not ({normalized_key(r["text"]) for r in rows}&forbidden)
    assert all(r["text"]==normalized_key(r["text"]) for r in rows if r["format"]=="stt")
    assert all(r["text"]!=normalized_key(r["text"]) for r in rows if r["format"]=="natural")
    tag_counts=Counter(t for r in rows for t in r["tags"])
    role_counts=Counter(e["role"] for r in rows for e in r["entities"])
    schema=json.loads((ROOT/"schema_v3.json").read_text(encoding="utf-8"))
    assert set(tag_counts)==set(schema["tags"]), "Missing training tags"
    assert set(role_counts)==set(schema["span_roles"]), "Missing training roles"
    audit=dict(seed=SEED,train=len(rows),family_counts=dict(family_counts),
               formats=dict(formats),origins=dict(Counter(r["origin"] for r in rows)),
               natural_replay=len(natural_idx),template_counts=dict(template_counts),
               distinct_replay_skeletons=len({skeleton(r) for r in rows if r["origin"]=="replay"}),
               distinct_new_templates=len(template_counts),retired_templates=retired_templates,tag_counts=dict(tag_counts),
               role_counts=dict(role_counts),user_training_retained=sum(normalized_key(r["text"]) in user_keys for r in rows),
               source_sha256=meta["dataset_sha256"],
               note="Quotas are generation families, not mutually exclusive semantic labels. Novel/STT are diagnostics already observed.")
    rng.shuffle(rows)
    data="".join(json.dumps(r,ensure_ascii=False)+"\n" for r in rows+held)
    out.mkdir(parents=True,exist_ok=True)
    with tempfile.TemporaryDirectory(dir=out) as tmp:
        temp=Path(tmp)
        (temp/"dataset.jsonl").write_text(data,encoding="utf-8")
        counts=validate(ROOT/"schema_v3.json",temp/"dataset.jsonl")
        assert counts=={"train":8000,"validation":400,"regression":5}
        for name in ("novel.jsonl","stt.jsonl"):
            (temp/name).write_bytes((source/name).read_bytes())
        audit["dataset_sha256"]=sha(temp/"dataset.jsonl")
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
