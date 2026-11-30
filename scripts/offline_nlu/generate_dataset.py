#!/usr/bin/env python3
"""Deterministic synthetic pilot corpus, with independent template/place pools."""
import argparse
import json
import random
from collections import Counter
from pathlib import Path
from validate_dataset import validate

ROOT = Path(__file__).resolve().parent
TRAIN = ["Torino", "Alba", "Cuneo", "Fossano", "Bra", "Susa", "Savona",
         "Genova", "Saluzzo", "Peveragno", "Limone Piemonte", "San Michele Mondovì",
         "Asti", "Cherasco", "Busca", "Ceva", "Entracque", "Ventimiglia", "Carmagnola",
         "Colle della Maddalena", "Sestriere", "Barcelonnette", "Ivrea"]
VALID = ["Bergamo", "Brescia", "Riva del Garda", "Bolzano", "Trento", "Merano",
         "Feltre", "Belluno", "Cortina d'Ampezzo", "Passo del Tonale", "Aosta",
         "Courmayeur", "Saint-Vincent", "Ponte di Legno", "Treviso", "Vicenza"]
STREETS = ["via Roma", "via del Ponte", "corso Francia", "piazza Garibaldi",
           "viale Europa", "via XX Settembre", "via dei Mille"]
VALID_STREETS = ["via delle Betulle", "corso Vittorio Emanuele", "piazza della Repubblica",
                 "via San Martino", "largo dei Tigli"]
TOURISM = [
    ("un belvedere", "BELVEDERE"), ("una vetta", "VETTA"),
    ("una cascata", "CASCATA"), ("un castello", "CASTELLO"),
    ("un lago", "LAGO"), ("una spiaggia", "SPIAGGIA"),
    ("delle terme naturali", "TERME_NATURALI"), ("delle rovine", "ROVINE"),
    ("un sito archeologico", "ARCHEOLOGIA"), ("un monumento", "MONUMENTO"),
    ("un museo", "MUSEO"), ("un parco", "PARCO"), ("un giardino", "GIARDINO"),
    ("una riserva naturale", "RISERVA"), ("un'attrazione turistica", "ATTRAZIONE"),
]
SERVICES = [
    ("mangiare", "RESTAURANT", "un ristorante", "Ho fame"),
    ("bere qualcosa", "BAR", "un bar", "Ho sete"),
    ("prendere un caffè", "CAFE", "una caffetteria", "Mi serve un caffè"),
    ("dormire", "HOTEL", "un albergo", "Devo trovare da dormire"),
    ("fare benzina", "FUEL", "un distributore", "Sono in riserva"),
]
DURATIONS = ["due ore", "un'ora e mezza", "45 minuti", "tre ore",
             "un'ora e quarantacinque minuti", "90 minuti", "mezz'ora"]
VALID_DURATIONS = ["settantacinque minuti", "2 ore e 15 minuti", "quattro ore",
                   "un'ora e venti", "35 minuti"]

def span(role, value):
    return (role, value)

def make(parts, tags, split, family):
    text = ""
    entities = []
    for part in parts:
        if isinstance(part, tuple):
            role, value = part
            entities.append(dict(role=role, start=len(text), end=len(text)+len(value), text=value))
            text += value
        else:
            text += part
    return dict(split=split, group=f"{split}-{family}", text=text, tags=tags, entities=entities)

def sample(r, split, family, i):
    v = split == "validation"
    a, b, c = r.sample(VALID if v else TRAIN, 3)
    d = span("DESTINATION", a)
    w, w2 = span("WAYPOINT", b), span("WAYPOINT", c)
    duration = span("DURATION", r.choice(VALID_DURATIONS if v else DURATIONS))
    action, service, noun, need = SERVICES[i % len(SERVICES)]
    poi = "POI_" + service
    tourist, category = TOURISM[i % len(TOURISM)]
    point = ["POINT_TO_POINT", "CURVY_LOW", "ASPHALT_ONLY"]
    loop = ["ROUND_TRIP", "CURVY_MEDIUM", "ASPHALT_ONLY"]
    near = ["NEARBY_SERVICE", "CURVY_LOW", "ASPHALT_ONLY", poi]
    if family == "address":
        streets = VALID_STREETS if v else STREETS
        s1, s2 = r.sample(streets, 2)
        def address(s, city):
            number = r.choice(["", " 12", " 7 bis", " 42"])
            return s + number + r.choice([" a ", ", ", " "]) + city
        x = span("DESTINATION", address(s1, a))
        y = span("WAYPOINT", address(s2, r.choice([a, b])))
        p = ["Raggiungi ", x, " facendo prima sosta in ", y] if v else r.choice([
            ["Andiamo in ", x, " passando da ", y],
            ["Portami in ", x, " via ", y],
            ["Voglio arrivare in ", x], ["Destinazione ", x, " con tappa in ", y]])
        return make(p, point, split, family)
    if family == "ordered":
        p = ["Prima ", w, ", poi ", w2, " e infine raggiungiamo ", d] if v else r.choice([
            ["Portami a ", d, " passando per ", w, " e ", w2],
            ["Andiamo a ", d, " via ", w],
            ["Raggiungiamo ", d, " facendo tappa a ", w]])
        return make(p, point, split, family)
    if family == "preferences":
        variant = i % 5
        choices = [
            (" senza autostrada", " escludendo le autostrade", ["AVOID_HIGHWAYS"], "CURVY_LOW"),
            (" con tante curve", " scegliendo le strade più tortuose", [], "CURVY_HIGH"),
            (" con tornanti", " privilegiando i tornanti", ["PREFER_HAIRPINS"], "CURVY_HIGH"),
            (" per un itinerario panoramico", " per una strada da turismo", [], "CURVY_MEDIUM"),
            (" anche su sterrato", " ammetto strade non asfaltate", [], "CURVY_LOW"),
        ]
        x,y,extra,curvy = choices[variant]
        tags = ["POINT_TO_POINT", curvy] + extra + ([] if variant==4 else ["ASPHALT_ONLY"])
        return make(["Vorrei raggiungere ", d, y] if v else ["Andiamo a ", d, x], tags, split, family)
    if family == "loop":
        p = ["Organizza un anello di ", duration, " tornando qui"] if v else r.choice([
            ["Facciamo un giro di ", duration],
            ["Vorrei un giro ad anello di ", duration],
            ["Giriamo per ", duration, " e torniamo al punto di partenza"]])
        # Include genuinely different route constraints to vary short templates.
        suffix, tags = r.choice([("",loop),(" senza autostrada",loop+["AVOID_HIGHWAYS"]),
            (" con tante curve",["ROUND_TRIP","CURVY_HIGH","ASPHALT_ONLY"]),
            (" evitando la pioggia",loop+["AVOID_BAD_WEATHER"])])
        return make(p+[suffix], tags, split, family)
    if family == "service":
        forms = [
            (["A ", d, " vorrei trovare ", noun] if v else ["Cerco ", noun, " a ", d], point+[poi]),
            (["Mi fermerei per ", action, " lungo il tragitto verso ", d] if v else
             ["Andiamo a ", d, " e fermiamoci per ", action, " lungo la strada"], point+[poi,"SERVICE_ALONG_ROUTE"]),
            (["A metà del tragitto verso ", d, " vorrei ", action] if v else
             ["Portami a ", d, " e a metà strada vorrei ", action], point+[poi,"SERVICE_ALONG_ROUTE","MIDPOINT"]),
            (["Per ", action, " facciamo sosta a ", span("STOP_LOCATION",b), " prima di arrivare a ", d] if v else
             ["Andiamo a ", d, " e fermiamoci per ", action, " a ", span("STOP_LOCATION",b)], point+[poi,"SERVICE_ALONG_ROUTE"]),
            (["Nel giro di ",duration," prevedi una sosta per ",action] if v else
             ["Facciamo un giro di ",duration," e fermiamoci per ",action],loop+[poi,"SERVICE_ALONG_ROUTE"]),
        ]
        p,t = forms[(i//len(SERVICES))%len(forms)]
        return make(p,t,split,family)
    if family == "nearby":
        # Enumerate service x template, rather than randomly retrying a finite
        # pool. The first 25 training examples cover all five services evenly.
        forms = [
            ["Qui vicino vorrei ", noun],
            ["Nelle vicinanze mi occorre ", noun],
            ["Puoi cercarmi nei dintorni ", noun, "?"],
            ["Mi indichi dove posso ", action, " nei paraggi?"],
        ] if v else [
            [need, ", troviamo ", noun],
            ["Trova ", noun, " vicino a me"],
            ["Dobbiamo ", action, " qui vicino"],
            ["Cercami ", noun, " per una sosta"],
            ["Dove possiamo ", action, " senza allontanarci?"],
            ["Portami al posto più vicino dove posso ", action],
            ["Ho bisogno di ", action, " da queste parti"],
            ["Facciamo una sosta qui in zona per ", action],
        ]
        p = forms[(i // len(SERVICES)) % len(forms)]
        return make(p,near,split,family)
    if family == "tourism":
        return make(["Nel percorso per ",d," includi ",tourist] if v else
                    ["Andiamo a ",d," passando da ",tourist],point+["TOURIST_"+category],split,family)
    if family == "weather":
        return make(["Per arrivare a ",d,", cerca un itinerario al riparo dal maltempo"] if v else
                    ["Portami a ",d," evitando le zone dove piove"],point+["AVOID_BAD_WEATHER"],split,family)
    if family == "negation":
        p = ["Annulla ",b,", la meta giusta è ",d] if v else r.choice([
            ["Non andare a ",b,", portami a ",d],["Andiamo a ",b,", anzi no, a ",d],
            ["Non voglio fermarmi a ",b,", vai direttamente a ",d]])
        return make(p,point,split,family)
    if family == "threshold":
        duration = span("DURATION", r.choice(["15 minuti","20 minuti","mezz'ora","40 minuti"] if not v else
                                               ["25 minuti","50 minuti","un quarto d'ora"]))
        return make(["Per ",d," preferisco non usare l'autostrada salvo un risparmio di ",duration] if v else
                    ["Portami a ",d," senza autostrada ma prendila se risparmio più di ",duration],
                    point+["AVOID_HIGHWAYS","HIGHWAY_THRESHOLD"],split,family)
    if family == "no_action":
        prompts = ["Che ore sono", "Raccontami una storia", "Mi piace la moto",
                   "Non voglio partire", "Buongiorno", "Quanto costa un casco",
                   "Dove ho lasciato i guanti", "Non avviare alcun percorso",
                   "Come si cambia una gomma", "Oggi sono stanco"]
        valid = ["Come stai", "La moto è parcheggiata", "Non organizzare viaggi",
                 "Spiegami il significato di turismo", "Mi leggi un libro",
                 "Non voglio un itinerario", "Quando è il mio compleanno"]
        return make([r.choice(valid if v else prompts),r.choice(["", ".", "!", " per favore", "?"])],
                    ["NO_ACTION"],split,family)
    raise ValueError(family)

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out",type=Path,required=True)
    parser.add_argument("--seed",type=int,default=47)
    args = parser.parse_args()
    rows = [json.loads(x) for x in (ROOT/"seed.jsonl").read_text(encoding="utf-8").splitlines()]
    used = {" ".join(x["text"].casefold().split()) for x in rows}
    r = random.Random(args.seed)
    # 34/5/5 original + 366/90 generated = 400/95/5.
    quotas = {
        "train": dict(address=60,ordered=38,preferences=35,loop=34,service=65,
                      nearby=25,tourism=45,weather=18,negation=23,threshold=13,no_action=10),
        "validation": dict(address=15,ordered=10,preferences=8,loop=8,service=15,
                           nearby=8,tourism=10,weather=4,negation=5,threshold=3,no_action=4),
    }
    for split, families in quotas.items():
        for family, n in families.items():
            i = made = 0
            while made < n and i < n*100:
                row = sample(r,split,family,i)
                i += 1
                key = " ".join(row["text"].casefold().split())
                if key in used:
                    continue
                used.add(key)
                made += 1
                row["id"] = f"synthetic-{split}-{family}-{made:03d}"
                rows.append(row)
            if made != n:
                raise RuntimeError(f"Exhausted {split}/{family}: {made}/{n}")
    args.out.parent.mkdir(parents=True,exist_ok=True)
    args.out.write_text("".join(json.dumps(x,ensure_ascii=False)+"\n" for x in rows),encoding="utf-8")
    print(validate(ROOT/"schema.json",args.out))
    print("Examples:",len(rows), "tags:",dict(Counter(t for x in rows if x["split"]=="train" for t in x["tags"])))

if __name__ == "__main__":
    main()
