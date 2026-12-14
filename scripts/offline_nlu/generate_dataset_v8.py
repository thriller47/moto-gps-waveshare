#!/usr/bin/env python3
"""V8a: independent contextual command corpus; do not relabel V7 route commands."""
import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path
import random
import re
import unicodedata

SEED = 4801
ROLES = ["STOP_TIME", "STOP_DISTANCE", "STOP_HALF", "STOP_SOON",
         "MAX_EXTRA_TIME", "MAX_EXTRA_DISTANCE", "PLACE", "STOP_NAME", "STOP_NUMBER"]
ACTIONS = ["STOP_COFFEE", "STOP_FUEL", "STOP_FOOD", "STOP_VIEWPOINT",
           "ADD_PLACE", "REPLACE_DESTINATION", "REMOVE_STOP", "REMOVE_NEXT",
           "MOVE_UP", "MOVE_DOWN", "REJECT"]
BIO = ["O"] + [p + r for r in ROLES for p in ("B-", "I-")]
SERVICES = {
    "STOP_COFFEE": ["un caffè", "un espresso", "una pausa caffè", "un bar", "una caffetteria"],
    "STOP_FUEL": ["fare benzina", "un rifornimento", "un distributore", "carburante"],
    "STOP_FOOD": ["pranzare", "mangiare qualcosa", "un ristorante", "una pausa pranzo"],
    "STOP_VIEWPOINT": ["un belvedere", "un punto panoramico", "una sosta panoramica"]
}
PLACES = ["Alba", "Cuneo", "Limone Piemonte", "Mondovì", "Saint-Martin-Vésubie",
          "Colle delle Finestre", "Bastia Mondovì", "Borgo San Dalmazzo", "Ventimiglia",
          "Barcelonnette", "Colle di Tenda", "Pian del Re", "Corso Nizza a Cuneo",
          "Via Roma 12 a Fossano", "Piazza Statuto a Torino", "Cortina d'Ampezzo",
          "Sestriere", "Bra", "Ormea", "Ceva", "Entracque", "Sampeyre", "Valdieri",
          "Boves", "Dogliani", "Garessio", "Peveragno", "Saint-Vincent", "Dronero",
          "San Michele Mondovì", "Verbania", "Sanremo", "Aosta", "Susa", "Menton",
          "Nizza", "Gap", "Briançon", "Saluzzo", "Pietraporzio", "Colle della Maddalena",
          "Roccavione", "Ponte di Nava", "Corso Giolitti a Cuneo", "Via Garibaldi a Bra",
          "Piazza Maggiore a Mondovì", "Racconigi", "Chiusa di Pesio"]
TIME = ["5 minuti", "10 minuti", "20 minuti", "25 minuti", "30 minuti",
        "45 minuti", "60 minuti", "90 minuti", "un quarto d'ora", "mezz'ora",
        "un'ora", "un'ora e mezza", "due ore", "venti minuti", "quarantacinque minuti",
        "dieci minuti", "sessanta minuti", "centoventi minuti", "15 minuti", "quindici minuti"]
DIST = ["10 km", "20 chilometri", "35 km", "50 km", "80 km", "100 chilometri",
        "120 km", "venti chilometri", "ottanta chilometri", "cento km", "150 km"]
BMIN = ["2 minuti", "3 minuti", "5 minuti", "7 minuti", "10 minuti", "15 minuti",
        "venti minuti", "cinque minuti", "dieci minuti"]
BKM = ["1 km", "2 km", "3 km", "5 km", "8 chilometri", "10 km", "venti chilometri"]
NUM = [str(n) for n in range(1,33)] + ["uno", "due", "tre", "quattro", "cinque",
        "sei", "sette", "otto", "nove", "dieci", "prima", "seconda", "terza", "quarta", "quinta", "sesta"]
# Split by wording family, not random rows of identical templates.
FORMS = {
    "train": {
        "service": ["Aggiungi una sosta per {S}{T}{B}", "Inserisci una tappa per {S}{T}{B}",
                    "Fermiamoci per {S}{T}{B}", "Vorrei programmare una pausa per {S}{T}{B}",
                    "Cerca lungo il percorso {S}{T}{B}", "Metti nel viaggio una fermata per {S}{T}{B}",
                    "Mi serve {S}{T}{B}", "{T0} vorrei {S}{B}", "Prevedi {S} sul tragitto{T}{B}"],
        "ADD_PLACE": ["Aggiungi una tappa a {P}", "Passiamo anche da {P}", "Inserisci {P} tra le tappe",
                      "Vorrei fare tappa a {P}", "Metti una fermata intermedia a {P}", "Aggiungi come tappa {P}"],
        "REPLACE_DESTINATION": ["Cambia destinazione con {P}", "Sostituisci la meta con {P}",
                                "Come arrivo metti {P}", "La nuova destinazione deve essere {P}",
                                "Vorrei finire il viaggio a {P}", "Modifica l'arrivo in {P}"],
        "REMOVE_STOP": ["Togli la tappa {N}", "Elimina la sosta {N}", "Rimuovi {N} dalle tappe",
                        "Cancella la fermata {N}", "La tappa {N} non mi serve più"],
        "REMOVE_NEXT": ["Salta la prossima tappa", "Togli la prossima fermata",
                        "Rimuovi la prossima sosta", "Non fermarti alla prossima tappa",
                        "Elimina la prima tappa rimasta", "Cancella la prossima fermata"],
        "MOVE_UP": ["Sposta la tappa {I} su", "Anticipa di una posizione la tappa {I}",
                    "Alza la tappa {I} nell'elenco", "Porta la fermata {I} una posizione più in alto"],
        "MOVE_DOWN": ["Sposta la tappa {I} giù", "Posticipa di una posizione la tappa {I}",
                      "Abbassa la tappa {I} nell'elenco", "Porta la fermata {I} una posizione più in basso"],
        "REJECT": ["Non aggiungere {S}{T}", "Non voglio fermarmi per {S}{T}", "Forse {S}{T} oppure no",
                   "Aggiungi {S}{T} e poi {S2}", "Aggiungi {S} tra 3,5 km{B}",
                   "Non andare a {P}", "Portami a {P}", "Quanto manca a {P}?",
                   "Non cambiare la destinazione in {P}", "Non togliere la tappa {N}",
                   "Aggiungi {S} massimo 5 minuti e 7 minuti", "Vorrei un itinerario nuovo verso {P}",
                   "Cerca {S} tra 999 minuti{B}", "Sposta la tappa {I} a caso"]
    },
    "validation": {
        "service": ["Possiamo inserire una fermata per {S}{T}{B}?", "Fissa una pausa per {S}{T}{B}",
                    "Sul nostro itinerario organizza {S}{T}{B}", "Mi piacerebbe {S}{T}{B}"],
        "ADD_PLACE": ["Facciamo una deviazione passando da {P}", "Vorrei includere {P} come tappa"],
        "REPLACE_DESTINATION": ["Terminiamo invece il viaggio a {P}", "Metti {P} al posto dell'arrivo attuale"],
        "REMOVE_STOP": ["Escludi dalle fermate {N}", "La fermata {N} va rimossa"],
        "REMOVE_NEXT": ["Annulla la prossima fermata", "La prima tappa residua va cancellata"],
        "MOVE_UP": ["Fai salire di un posto la tappa {I}", "La fermata {I} deve precedere quella subito prima"],
        "MOVE_DOWN": ["Fai scendere di un posto la tappa {I}", "La fermata {I} deve seguire quella subito dopo"],
        "REJECT": ["Non inserire la pausa per {S}{T}", "Non toccare la tappa {N}",
                   "Mi servono sia {S} sia {S2}{T}", "Forse raggiungeremo {P}", "Portami direttamente a {P}",
                   "Cerca {S} tra -5 minuti{B}", "Cambia {P} oppure no"]
    },
    "heldout": {
        "service": ["Nel tragitto che stiamo facendo vorrei {S}{T}{B}", "Prepara una fermata intermedia per {S}{T}{B}",
                    "Troviamo dove fermarci per {S}{T}{B}", "Se è possibile, organizziamo {S}{T}{B}"],
        "ADD_PLACE": ["Facciamo una fermata supplementare in località {P}", "Voglio che {P} diventi una tappa intermedia"],
        "REPLACE_DESTINATION": ["Non arriviamo più alla meta prevista: termina a {P}", "L'arrivo del viaggio da ora è {P}"],
        "REMOVE_STOP": ["Vorrei cancellare dall'itinerario la fermata {N}", "Non tenere più la tappa {N}"],
        "REMOVE_NEXT": ["Prosegui oltre la prossima tappa", "La prossima fermata non va effettuata"],
        "MOVE_UP": ["Metti una posizione prima la fermata {I}", "Inverti la tappa {I} con la precedente"],
        "MOVE_DOWN": ["Metti una posizione dopo la fermata {I}", "Inverti la tappa {I} con la seguente"],
        "REJECT": ["Lascia stare l'idea di {S}{T}", "Non eliminare la fermata {N}",
                   "Prima {S}, poi {S2}{T}", "Mi dici qualcosa di {P}?", "Avvia un altro viaggio verso {P}",
                   "Cerca {S} tra 700 km{B}", "Non spostare la tappa {I}"]
    }
}
QUOTAS = {
    "train": dict.fromkeys(SERVICES, 350) | {"ADD_PLACE": 200, "REPLACE_DESTINATION": 180,
        "REMOVE_STOP": 220, "REMOVE_NEXT": 24, "MOVE_UP": 100, "MOVE_DOWN": 100, "REJECT": 500},
    "validation": dict.fromkeys(SERVICES, 60) | {"ADD_PLACE": 40, "REPLACE_DESTINATION": 30,
        "REMOVE_STOP": 35, "REMOVE_NEXT": 8, "MOVE_UP": 20, "MOVE_DOWN": 20, "REJECT": 90},
    "heldout": dict.fromkeys(SERVICES, 60) | {"ADD_PLACE": 40, "REPLACE_DESTINATION": 30,
        "REMOVE_STOP": 35, "REMOVE_NEXT": 8, "MOVE_UP": 20, "MOVE_DOWN": 20, "REJECT": 90}
}
def key(text):
    text = unicodedata.normalize("NFD", text.casefold())
    return " ".join(re.sub(r"[^\w\s]", " ", "".join(c for c in text
        if unicodedata.category(c) != "Mn")).split())

def fragment(text, role=None):
    return text, ([] if role is None else [dict(role=role, start=0, end=len(text), text=text)])

def join(*parts):
    text, spans = "", []
    for value, entities in parts:
        spans += [dict(e, start=e["start"]+len(text), end=e["end"]+len(text)) for e in entities]
        text += value
    return text, spans

def timing(rng, leading=False):
    mode = rng.randrange(4 if leading else 5)
    if mode == 4:
        return fragment("")
    if mode == 0:
        q = join(fragment(rng.choice(["tra ", "fra "])), fragment(rng.choice(TIME), "STOP_TIME"))
    elif mode == 1:
        q = join(fragment(rng.choice(["tra ", "fra "])), fragment(rng.choice(DIST), "STOP_DISTANCE"))
    elif mode == 2:
        q = fragment(rng.choice(["a metà percorso", "a metà strada", "a metà del tragitto"]), "STOP_HALF")
    else:
        q = fragment(rng.choice(["appena possibile", "alla prima occasione utile"]), "STOP_SOON")
    return q if leading else join(fragment(" "), q)

def budget(rng):
    mode = rng.randrange(4)
    if mode == 0: return fragment("")
    prefix = fragment(rng.choice([", massimo ", ", deviazione massima ",
                                  " senza allungare il tragitto di più di "]))
    t = fragment(rng.choice(BMIN), "MAX_EXTRA_TIME")
    d = fragment(rng.choice(BKM), "MAX_EXTRA_DISTANCE")
    return join(prefix, t if mode == 1 else d if mode == 2 else join(t,fragment(" e "),d))

def render(template, rng, action):
    kind = action if action in SERVICES else rng.choice(list(SERVICES))
    other = rng.choice([k for k in SERVICES if k != kind])
    p = rng.choice(PLACES)
    n = fragment(rng.choice(PLACES), "STOP_NAME") if rng.random()<.5 else fragment(rng.choice(NUM),"STOP_NUMBER")
    slots = {"S": fragment(rng.choice(SERVICES[kind])), "S2": fragment(rng.choice(SERVICES[other])),
             "T": timing(rng), "T0": timing(rng, True), "B": budget(rng),
             "P": fragment(p, "PLACE"), "N": n, "I": fragment(rng.choice(NUM), "STOP_NUMBER")}
    parts = []
    pos = 0
    for m in re.finditer(r"\{([A-Z0-9]+)\}", template):
        parts += [fragment(template[pos:m.start()]), slots[m.group(1)]]
        pos = m.end()
    parts.append(fragment(template[pos:]))
    text, entities = join(*parts)
    if action == "REJECT": entities = []
    # Apply STT-like lowercase and punctuation stripping using a source map;
    # all entity offsets are recalculated, never guessed.
    if rng.random()<.60:
        chars, offsets = [], []
        for i,c in enumerate(text):
            v = c.lower()
            if c.isspace() or unicodedata.category(c).startswith("P"):
                v = " "
                if not chars or chars[-1]==" ": continue
            for ch in v:
                chars.append(ch); offsets.append(i)
        if chars and chars[-1]==" ": chars.pop(); offsets.pop()
        clean = "".join(chars)
        new=[]
        for e in entities:
            ix=[j for j,i in enumerate(offsets) if e["start"]<=i<e["end"]]
            assert ix
            a,b=ix[0],ix[-1]+1
            new.append(dict(role=e["role"],start=a,end=b,text=clean[a:b]))
        text, entities = clean,new
    return text, entities

REGRESSION = [
    ("aggiungi una tappa per un caffe tra 15 minuti", "STOP_COFFEE", "STOP_TIME", "15 minuti"),
    ("aggiungi una tappa per un caffè tra quindici minuti", "STOP_COFFEE", "STOP_TIME", "quindici minuti"),
    ("inserisci una tappa intermedia per un caffè fra un quarto d'ora", "STOP_COFFEE", "STOP_TIME", "un quarto d'ora"),
    ("Aggiungi una sosta per un caffè tra 15 minuti", "STOP_COFFEE", "STOP_TIME", "15 minuti"),
]
def build():
    rng = random.Random(SEED)
    regression = []
    seen = set()
    for i,(text,action,role,value) in enumerate(REGRESSION):
        a=text.index(value)
        k=key(text)
        assert k not in seen
        seen.add(k)
        regression.append(dict(id=f"v8a-reg-{i}",split="regression",family="user-regression",
                               text=text,action=action,entities=[dict(role=role,start=a,end=a+len(value),text=value)]))
    rows=[]
    for split, quotas in QUOTAS.items():
        for action,count in quotas.items():
            family="service" if action in SERVICES else action
            forms=FORMS[split][family]
            made=0
            attempts=0
            while made<count:
                idx=attempts%len(forms)
                attempts+=1
                template=forms[idx]
                if action=="REMOVE_NEXT":
                    # Few distinct no-slot utterances; polite framing is
                    # explicit and disjoint by split.
                    variants={"train":["","Per favore, ","Ti chiedo di ","Moto GPS, "],
                              "validation":["","Per cortesia, ","Puoi per favore: ","Per piacere, "],
                              "heldout":["","Ti prego, ","Comando: ","Gentilmente, "]}[split]
                    template=variants[((attempts-1)//len(forms))%len(variants)]+template
                text,entities=render(template,rng,action)
                k=key(text)
                if k not in seen:
                    seen.add(k)
                    rows.append(dict(id=f"v8a-{split}-{action}-{made}",split=split,
                        family=f"{split}/{family}/{idx}",text=text,action=action,entities=entities))
                    made+=1
                if attempts>max(2000,count*300):
                    raise RuntimeError(f"Exhausted {split}/{action}: {made}/{count}")
    rows+=regression
    validate(rows)
    return rows

def validate(rows):
    assert len({r["id"] for r in rows})==len(rows)
    assert len({key(r["text"]) for r in rows})==len(rows)
    counts=Counter((r["split"],r["action"]) for r in rows)
    for split,quota in QUOTAS.items():
        assert all(counts[split,a]==n for a,n in quota.items())
    for r in rows:
        last=0
        roles=[]
        for e in sorted(r["entities"],key=lambda x:x["start"]):
            assert e["role"] in ROLES and last<=e["start"]<e["end"]<=len(r["text"])
            assert r["text"][e["start"]:e["end"]]==e["text"]
            last=e["end"]; roles.append(e["role"])
        assert r["action"] in ACTIONS
        if r["action"] in SERVICES:
            assert sum(x.startswith("STOP_") for x in roles)<=1
            assert set(roles) <= {"STOP_TIME","STOP_DISTANCE","STOP_HALF","STOP_SOON",
                                  "MAX_EXTRA_TIME","MAX_EXTRA_DISTANCE"}
            assert len(roles)==len(set(roles))
        elif r["action"] in ["ADD_PLACE","REPLACE_DESTINATION"]: assert roles==["PLACE"]
        elif r["action"]=="REMOVE_STOP": assert roles in [["STOP_NAME"],["STOP_NUMBER"]]
        elif r["action"] in ["MOVE_UP","MOVE_DOWN"]: assert roles==["STOP_NUMBER"]
        else: assert not roles

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--out",type=Path,required=True)
    args=p.parse_args()
    rows=build()
    args.out.mkdir(parents=True,exist_ok=True)
    data="".join(json.dumps(r,ensure_ascii=False,sort_keys=True)+"\n" for r in rows).encode()
    file=args.out/"dataset.jsonl"
    if file.exists() and file.read_bytes()!=data: raise ValueError("Existing different corpus; use a new directory")
    file.write_bytes(data)
    audit=dict(seed=SEED, sha256=hashlib.sha256(data).hexdigest(),
               counts=dict(Counter(r["split"] for r in rows)),
               actions=dict(Counter(r["action"] for r in rows)),
               roles=dict(Counter(e["role"] for r in rows for e in r["entities"])),
               split_strategy="disjoint template families, normalized exact dedup, user regression excluded")
    (args.out/"corpus_audit.json").write_text(json.dumps(audit,ensure_ascii=False,indent=2)+"\n")
    print(json.dumps(audit,ensure_ascii=False,indent=2))
if __name__=="__main__": main()
