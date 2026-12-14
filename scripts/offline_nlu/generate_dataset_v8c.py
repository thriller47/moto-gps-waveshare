#!/usr/bin/env python3
"""V8c: explicit excluded destination, contrastive corpus and frozen V8b benchmarks."""
import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path
import random
import re
import generate_dataset_v8b as b
import generate_dataset_v8 as a

SEED = 4803
BASELINE_SHA = "8b51796f663c261ea6ee7a8ea309b2d76f885cecd4f2217838937f2fd358f78e"
ACTIONS, SERVICES = b.ACTIONS, b.SERVICES
ROLES = b.ROLES + ["PREVIOUS_PLACE"]
BIO = ["O"] + [p+r for r in ROLES for p in ("B-", "I-")]
TRAIN = dict.fromkeys(SERVICES,450) | dict(ADD_PLACE=400, REPLACE_DESTINATION=1000,
    REMOVE_STOP=850, REMOVE_NEXT=250, MOVE_UP=500, MOVE_DOWN=500, REJECT=1700)
REPLAY = dict.fromkeys(SERVICES,350) | dict(ADD_PLACE=200, REPLACE_DESTINATION=200,
    REMOVE_STOP=300, REMOVE_NEXT=100, MOVE_UP=200, MOVE_DOWN=200, REJECT=600)
SUITE = b.SUITE.copy()
HISTORICAL = {"v8a_validation":"v8a_validation", "heldout":"heldout",
              "validation":"v8b_validation", "blind":"v8b_blind", "regression":"regression"}
QUOTAS = {"train":TRAIN, "validation":SUITE, "blind":SUITE,
          **{s:SUITE for s in HISTORICAL.values() if s!="regression"}}
PLACES = {
    "train": b.PLACES["train"] + ["Roma","Genova","Asti","Ivrea","Biella","Pavia","Novara",
        "Via Dante 18 a Milano","Piazza Castello a Torino","Piazza Europa a Cuneo",
        "Passo del Faiallo","Bardonecchia","San Bernardo di Mendatica","Finale Emilia",
        "Mezzana", "Secondigliano"],
    "validation": ["Capriate San Gervasio","Cremona","Mantova","Sabbioneta","Desenzano del Garda",
        "Iseo","Lovere","Pisogne","Edolo","Bormio","Tirano","Grosio","Chiavenna","Madesimo",
        "Morbegno","Sondrio","Colico","Domaso","Menaggio","Bellagio","Varenna","Lecco",
        "Ballabio","Introbio","Premana","Via Manzoni 21 a Bergamo","Piazza della Loggia a Brescia",
        "Passo del Mortirolo"],
    "blind": ["Urbino","Urbania","Fermignano","Cagli","Acqualagna","Fossombrone","Pergola",
        "Sassocorvaro","Pennabilli","San Leo","Verucchio","Santarcangelo di Romagna",
        "Macerata Feltria","Montecopiolo","Frontino","Carpegna","Piobbico","Apecchio",
        "Mercatello sul Metauro","Borgo Pace","Gualdo Tadino","Nocera Umbra","Spello",
        "Bevagna","Montefalco","Trevi","Via Flaminia 12 a Fano","Piazza del Popolo a Pesaro"]
}
FORMS = {
"train": {
"service": [
    "Mi fermerei per {S}{T}{B}","Organizza sul percorso una pausa per {S}{T}{B}",
    "Ci sarebbe modo di fare una sosta per {S}{T}{B}","Sul tragitto prevedi una fermata per {S}{T}{B}",
    "Mi piacerebbe trovare un posto per {S}{T}{B}","Durante la navigazione cerca {S}{T}{B}",
    "Possiamo fare una pausa per {S}{T}{B}?","Pianifica una sosta per {S}{T}{B}",
    "Aggiungi alla navigazione una fermata per {S}{T}{B}","Continuiamo ma prevediamo {S}{T}{B}"],
"ADD_PLACE": [
    "Tra le fermate voglio anche {P}","Inserisci nel giro un passaggio da {P}",
    "Senza cambiare arrivo metti una tappa a {P}","Aggiungi {P} al percorso come fermata",
    "Tocchiamo anche {P} durante il viaggio","Fai entrare {P} tra le tappe del giro",
    "Vorrei passare anche da {P}","Mantieni la meta e inserisci una sosta a {P}"],
"REPLACE_DESTINATION": [
    "Non più {Q} come arrivo, ma {P}","Il nuovo arrivo è {P}, non {Q}",
    "Invece di raggiungere {Q}, termina a {P}","Concludiamo il giro a {P} anziché a {Q}",
    "Sostituisci la destinazione {Q} con {P}","Cambia la meta da {Q} a {P}",
    "Rinuncio alla destinazione {Q}, scelgo {P}","Al posto di {Q} la destinazione sarà {P}",
    "Voglio arrivare a {P} e non più a {Q}","Metti {P} come arrivo invece di {Q}",
    "La meta passa da {Q} a {P}","Scarta {Q} come meta e usa {P}",
    "Non terminare il viaggio a {Q}; il nuovo arrivo è {P}","Da {Q} a {P}, cambia solo l'arrivo",
    "Ora la meta è {P} e prima era {Q}","Adesso come destinazione voglio {P} invece di {Q}",
    "Ora l'arrivo finale sarà {P}","Da ora in poi termina a {P}",
    "D'ora in avanti l'arrivo è {P}","A partire da oggi la meta è {P}",
    "Adesso la destinazione diventa {P}","Il nuovo punto di arrivo da adesso è {P}",
    "Al momento voglio cambiare l'arrivo in {P}","Metti come destinazione finale {P}",
    "Resta lo stesso giro ma con meta {P}","Cambia soltanto il punto di arrivo in {P}",
    "Il viaggio terminerà invece a {P}","Scegli subito {P} come nuova meta"],
"REMOVE_STOP": [
    "Non voglio più includere la tappa {N}","La fermata {N} non deve più far parte del giro",
    "Non facciamo più la tappa {N}","La tappa {N} non va tenuta nel percorso",
    "La fermata {N} deve uscire dall'itinerario","Voglio continuare senza la tappa {N}",
    "Non passiamo più dalla fermata {N}","Non mi serve più la tappa {N}",
    "Non teniamo la fermata {N} in programma","La sosta {N} va tolta",
    "Elimina dal programma solamente la tappa {N}","Cancella la fermata {N} ma non le altre",
    "Fai a meno della fermata {N}","La fermata {N} non è più necessaria",
    "Rinuncia alla tappa {N}","Vorrei che la sosta {N} sparisse dall'elenco",
    "La tappa {N} può essere cancellata","Togli dal nostro itinerario la fermata {N}"],
"REMOVE_NEXT": [
    "Non raggiungere la prossima fermata","Vai oltre la prima tappa non visitata",
    "Non facciamo la tappa imminente","Salta la fermata che viene ora",
    "Togli la prima sosta ancora da fare","La prossima fermata non va fatta",
    "Prosegui oltre la prima tappa rimanente","Evita la prima fermata che resta",
    "La prossima tappa può essere omessa","Cancella la tappa subito in programma",
    "Non includere più la prossima sosta","La fermata imminente può essere saltata",
    "Passa direttamente oltre la prima tappa rimasta","Non occorre la prossima fermata",
    "Fai a meno della prima sosta prevista","La sosta che viene ora non serve più",
    "La prossima tappa va rimossa dal viaggio","Non voglio effettuare la prima fermata residua",
    "Ignoriamo la prossima sosta","Rinunciamo alla tappa imminente",
    "Non serve più la tappa che stiamo per raggiungere","Supera la prossima fermata senza sostare"],
"MOVE_UP": [
    "Fai la fermata {I} un posto prima","Inverti la fermata {I} con la tappa che attualmente la precede",
    "La fermata {I} va sopra quella che la precede","Spostiamo prima di un posto la tappa {I}",
    "La tappa {I} deve precedere quella immediatamente precedente","Fai risalire la tappa {I} nell'elenco di una posizione",
    "Esegui prima la fermata {I} scambiandola con quella precedente","Anticipiamo la tappa {I} di una posizione",
    "Scambia la posizione della fermata {I} con la tappa prima di lei","Diminuisci di una posizione l'indice della tappa {I}"],
"MOVE_DOWN": [
    "Fai la fermata {I} un posto dopo","Inverti la fermata {I} con la tappa che attualmente la segue",
    "La fermata {I} va sotto quella che la segue","Spostiamo dopo di un posto la tappa {I}",
    "La tappa {I} deve seguire quella immediatamente successiva","Fai scendere la tappa {I} nell'elenco di una posizione",
    "Esegui dopo la fermata {I} scambiandola con quella successiva","Posticipiamo la tappa {I} di una posizione",
    "Scambia la posizione della fermata {I} con la tappa dopo di lei","Aumenta di una posizione l'indice della tappa {I}"],
"REJECT": [
    "La fermata {N} deve rimanere nel giro","La tappa {N} resta dov'è",
    "Non eliminare dal percorso la fermata {N}","La sosta {N} non va tolta",
    "Non voglio rinunciare alla tappa {N}","Conserva la fermata {N} nel programma",
    "La tappa {N} non deve uscire dall'itinerario","Non è necessario cancellare la fermata {N}",
    "La fermata {N} non va saltata","La sosta {N} va mantenuta",
    "Non modificare la posizione della tappa {I}","Lascia la fermata {I} nello stesso posto",
    "Non anticipiamo la fermata {I}","Non posticipiamo la fermata {I}",
    "Non cambiare la meta in {P}","Mantieni l'arrivo a {P}",
    "Non sostituire la meta {Q} con {P}","Forse cambieremo la destinazione in {P}",
    "Potremmo andare a {P}, ma non decidiamo ora","Mi chiedo se andare a {P}",
    "Non programmare alcuna sosta per {S}{T}","Accantona l'idea di {S}{T}",
    "Non mi interessa fermarmi per {S}{T}","Rinunciamo alla pausa per {S}{T}",
    "Niente fermata per {S}{T}","Non cercare una pausa per {S}{T}",
    "Prevedi una sosta per {S} e una seconda per {S2}{T}",
    "Vorrei sia {S} sia {S2}{T}","Organizza due fermate, una per {S} e una per {S2}{T}",
    "Programma {S}{T} e in seguito {S2}","Cerca prima {S} poi {S2}{T}",
    "Aggiungi {P} e togli la fermata {N}","Cambia l'arrivo in {P} e inserisci {Q} come tappa",
    "Trova {S} fra -8 minuti{B}","Cerca {S} tra meno cinque minuti{B}",
    "Prevedi {S} fra −12 minuti{B}","Trova {S} tra 0 minuti{B}",
    "Cerca {S} tra 3,5 km{B}","Cerca {S} fra 2.5 chilometri{B}",
    "Programma {S} tra 999 minuti{B}","Organizza {S} fra 700 km{B}",
    "Cerca {S} con deviazione massima -3 km","Sposta la tappa -2 una posizione prima",
    "Quanto manca per {P}?","Mostrami il meteo a {P}","Avvia una nuova navigazione verso {P}",
    "Non fare nessuna modifica al percorso","Non saltare la prossima fermata",
    "Cerca {S} con due limiti di 5 e 10 minuti"]
},
"validation":{
"service":["Durante questa navigazione predisponi {S}{T}{B}","Trovami una pausa utile per {S}{T}{B}",
    "Metti in programma una fermata per {S}{T}{B}","Sul percorso attuale vorrei fermarmi per {S}{T}{B}"],
"ADD_PLACE":["Fai figurare {P} fra le fermate intermedie","Aggiungiamo un passaggio intermedio in località {P}"],
"REPLACE_DESTINATION":["Da questo istante l'arrivo si sposta da {Q} verso {P}",
    "La meta diventa {P} al posto di quella fissata a {Q}","Per l'arrivo ora scegli {P}"],
"REMOVE_STOP":["La fermata {N} non deve più comparire nel viaggio","Escludiamo la sosta {N} dal percorso"],
"REMOVE_NEXT":["Oltrepassa la tappa che dobbiamo fare per prima","Rinuncia alla prima fermata ancora prevista",
    "La tappa più imminente va tralasciata","Non effettuare la fermata che viene per prima"],
"MOVE_UP":["Fai slittare la tappa {I} al posto subito precedente","Metti la fermata {I} prima della sua attuale vicina precedente"],
"MOVE_DOWN":["Fai slittare la tappa {I} al posto subito successivo","Metti la fermata {I} dopo la sua attuale vicina successiva"],
"REJECT":["La fermata {N} va lasciata fra le tappe","Non toccare l'ordine della tappa {I}",
    "Non scegliere {P} al posto di {Q} come meta","Non occorre una pausa per {S}{T}",
    "Trova due posti separati per {S} e {S2}{T}","Cerca {S} tra -9 minuti{B}",
    "Forse cambieremo arrivo in {P}","Dimmi che tempo fa a {P}"]
},
"blind":{
"service":["Nel nostro tragitto ritagliami una pausa per {S}{T}{B}","Individua sulla strada una fermata per {S}{T}{B}",
    "Durante il giro fammi trovare un posto per {S}{T}{B}","Aggiungiamo al giro un momento per {S}{T}{B}"],
"ADD_PLACE":["Vorrei includere una visita intermedia in località {P}","Fai una fermata supplementare passando da {P}"],
"REPLACE_DESTINATION":["L'ultimo punto del giro sarà {P} e non quello previsto a {Q}",
    "Abbandona come arrivo {Q} e concludi invece a {P}","D'ora in poi il punto finale sarà {P}"],
"REMOVE_STOP":["La sosta {N} non è più da effettuare","Rimuoviamo la fermata {N} dal programma attuale"],
"REMOVE_NEXT":["Lascia fuori la prima tappa ancora da raggiungere","Sorpassa la prima sosta in programma",
    "Prosegui tralasciando la fermata che viene adesso","La prossima fermata possiamo ometterla"],
"MOVE_UP":["Inverti la fermata {I} con quella che la precede attualmente","Porta la tappa {I} al posto immediatamente prima"],
"MOVE_DOWN":["Inverti la fermata {I} con quella che la segue attualmente","Porta la tappa {I} al posto immediatamente dopo"],
"REJECT":["La fermata {N} deve continuare a essere una tappa","La tappa {I} rimane nella posizione attuale",
    "Lascia l'arrivo a {Q}, non spostarlo a {P}","Lasciamo perdere l'ipotesi di {S}{T}",
    "Pianifica una fermata per {S} più un'altra per {S2}{T}","Organizza {S} fra −11 minuti{B}",
    "Magari un giorno arriveremo a {P}","Raccontami la storia di {P}"]
}}
FRAMES = {
    "train":["{}","Per favore: {}","Moto Chat: {}","Ascolta: {}","Un'altra modifica: {}",
             "Sul giro in corso: {}","Ti chiedo questo: {}","Se possibile: {}",
             "Per il viaggio: {}","A proposito del percorso: {}","Gentilmente: {}","Ho una richiesta: {}"],
    "validation":["{}","Per piacere: {}","Ecco la richiesta: {}"],
    "blind":["{}","Per cortesia: {}","Sul giro attuale: {}"]
}
PAIRS = [
    ("REMOVE_STOP","REJECT","La tappa {N} deve sparire dal giro","La tappa {N} deve restare nel giro",80),
    ("REMOVE_STOP","REJECT","Non teniamo più la sosta {N}","Non eliminiamo la sosta {N}",80),
    ("REPLACE_DESTINATION","REJECT","Sostituisci come arrivo {Q} con {P}","Non sostituire come arrivo {Q} con {P}",80),
    ("MOVE_UP","MOVE_DOWN","Scambia la tappa {I} con la fermata immediatamente prima","Scambia la tappa {I} con la fermata immediatamente dopo",60),
    ("MOVE_UP","REJECT","Anticipa nell'elenco la fermata {I} di un posto","Non anticipare nell'elenco la fermata {I} di un posto",40),
    ("MOVE_DOWN","REJECT","Posticipa nell'elenco la fermata {I} di un posto","Non posticipare nell'elenco la fermata {I} di un posto",40),
    ("REMOVE_NEXT","REJECT","Tralascia la prima tappa ancora prevista nel giro","Non tralasciare la prima tappa ancora prevista nel giro",10)
]

def render(template,rng,action,split):
    kind=action if action in SERVICES else rng.choice(list(SERVICES))
    other=rng.choice([k for k in SERVICES if k!=kind])
    p,q=rng.sample(PLACES[split],2)
    number=rng.choice(a.NUM)
    n=a.fragment(rng.choice(PLACES[split]),"STOP_NAME") if rng.random()<.5 else a.fragment(number,"STOP_NUMBER")
    slots={"S":a.fragment(rng.choice(SERVICES[kind])), "S2":a.fragment(rng.choice(SERVICES[other])),
           "T":a.timing(rng),"B":a.budget(rng),"P":a.fragment(p,"PLACE"),
           "Q":a.fragment(q,"PREVIOUS_PLACE" if action=="REPLACE_DESTINATION" else None),
           "N":n,"I":a.fragment(number,"STOP_NUMBER")}
    parts,pos=[],0
    for m in re.finditer(r"\{([A-Z0-9]+)\}",template):
        parts += [a.fragment(template[pos:m.start()]),slots[m.group(1)]]
        pos=m.end()
    parts.append(a.fragment(template[pos:]))
    text,entities=a.join(*parts)
    if action=="REJECT": entities=[]
    if rng.random()<.6: text,entities=b.stt(text,entities)
    return text,entities

def has_old_unlabelled_place(r):
    # V8b new training templates with Q were deliberately unlabelled in V8b.
    # Do not replay those contradictory targets under the new BIO schema.
    f=r["family"].split("/")
    if r["action"]!="REPLACE_DESTINATION" or f[:2]!=["v8b","train"]: return False
    if len(f)==4 and f[2]=="REPLACE_DESTINATION":
        return "{Q}" in b.FORMS["train"]["REPLACE_DESTINATION"][int(f[3])]
    return False

def validate(rows):
    assert len({r["id"] for r in rows})==len(rows)
    assert len({a.key(r["text"]) for r in rows})==len(rows)
    expected={(s,act):n for s,q in QUOTAS.items() for act,n in q.items()}
    expected["regression","STOP_COFFEE"]=4
    assert Counter((r["split"],r["action"]) for r in rows)==expected
    for r in rows:
        last,roles=0,[]
        for e in sorted(r["entities"],key=lambda e:e["start"]):
            assert e["role"] in ROLES and last<=e["start"]<e["end"]<=len(r["text"])
            assert r["text"][e["start"]:e["end"]]==e["text"]
            last=e["end"]; roles.append(e["role"])
        act=r["action"]; assert act in ACTIONS
        if act in SERVICES:
            assert len(roles)==len(set(roles))
            assert sum(x.startswith("STOP_") for x in roles)<=1
            assert set(roles)<=set(ROLES[:6])
        elif act=="REPLACE_DESTINATION":
            assert roles.count("PLACE")==1 and roles.count("PREVIOUS_PLACE")<=1 and len(roles)<=2
            assert set(roles)<={"PLACE","PREVIOUS_PLACE"}
        elif act=="ADD_PLACE": assert roles==["PLACE"]
        elif act=="REMOVE_STOP": assert roles in (["STOP_NAME"],["STOP_NUMBER"])
        elif act in ("MOVE_UP","MOVE_DOWN"): assert roles==["STOP_NUMBER"]
        else: assert not roles
    for s in ("validation","blind"):
        old_places=set(b.PLACES["train"]+b.PLACES["validation"]+b.PLACES["blind"]+PLACES["train"])
        assert not {a.key(p) for p in PLACES[s]} & {a.key(p) for p in old_places}
    assert not {a.key(p) for p in PLACES["blind"]}&{a.key(p) for p in PLACES["validation"]}

def build():
    baseline=b.build()
    digest=hashlib.sha256(b.canonical(baseline)).hexdigest()
    if digest!=BASELINE_SHA: raise ValueError(f"V8b corpus mismatch: {digest}")
    rng=random.Random(SEED)
    seen={a.key(r["text"]) for r in baseline}
    rows=[dict(r,split=HISTORICAL[r["split"]]) for r in baseline if r["split"]!="train"]
    for act,n in REPLAY.items():
        pool=[r for r in baseline if r["split"]=="train" and r["action"]==act and not has_old_unlabelled_place(r)]
        assert len(pool)>=n,(act,len(pool),n)
        rows.extend(r.copy() for r in rng.sample(pool,n))
    counts=Counter((r["split"],r["action"]) for r in rows)
    def append(s,act,text,entities,family):
        rows.append(dict(id=f"v8c-{s}-{act}-{counts[s,act]}",split=s,family=family,
            text=text,action=act,entities=entities))
        counts[s,act]+=1; seen.add(a.key(text))
    for idx,(left,right,x,y,target) in enumerate(PAIRS):
        made=0
        for attempt in range(10000):
            if made==target: break
            frame=FRAMES["train"][attempt%len(FRAMES["train"])]
            seed=rng.randrange(2**32)
            t1,e1=render(frame.format(x),random.Random(seed),left,"train")
            t2,e2=render(frame.format(y),random.Random(seed),right,"train")
            k1,k2=a.key(t1),a.key(t2)
            if k1==k2 or k1 in seen or k2 in seen: continue
            family=f"v8c/train/contrast/{idx}/{made}"
            append("train",left,t1,e1,family); append("train",right,t2,e2,family)
            made+=1
        if made!=target: raise RuntimeError(f"contrast {idx}: {made}/{target}")
    for s in ("train","validation","blind"):
        for act,target in QUOTAS[s].items():
            if counts[s,act]>target: raise ValueError(f"quota exceeded {s}/{act}")
            family="service" if act in SERVICES else act
            forms=FORMS[s][family]
            for attempt in range(100000):
                if counts[s,act]==target: break
                idx=attempt%len(forms)
                frame=FRAMES[s][(attempt//len(forms))%len(FRAMES[s])]
                template=forms[idx]
                text,entities=render(frame.format(template),rng,act,s)
                if a.key(text) in seen: continue
                for literal in re.findall(r"(?<!\w)[-−]\d+|\d+[,.]\d+",template):
                    assert literal in text,(template,text)
                append(s,act,text,entities,f"v8c/{s}/{family}/{idx}")
            if counts[s,act]!=target: raise RuntimeError(f"quota {s}/{act}: {counts[s,act]}/{target}")
    validate(rows)
    frozen={r["id"]:dict(r,split=HISTORICAL[r["split"]]) for r in baseline if r["split"]!="train"}
    actual={r["id"]:r for r in rows if r["split"] in HISTORICAL.values()}
    assert actual==frozen
    assert sum(e["role"]=="PREVIOUS_PLACE" for r in rows if r["split"]=="train" for e in r["entities"])>=300
    return rows

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out",type=Path,required=True)
    args=parser.parse_args()
    rows=build(); data=b.canonical(rows)
    args.out.mkdir(parents=True,exist_ok=True)
    file=args.out/"dataset.jsonl"
    if file.exists() and file.read_bytes()!=data: raise ValueError("Existing different corpus; use a new directory")
    file.write_bytes(data)
    audit=dict(seed=SEED,sha256=hashlib.sha256(data).hexdigest(),baseline_sha256=BASELINE_SHA,
        counts=dict(Counter(r["split"] for r in rows)),replay=sum(REPLAY.values()),
        contrast_pairs=sum(p[-1] for p in PAIRS),
        role_counts={s:dict(Counter(e["role"] for r in rows if r["split"]==s for e in r["entities"])) for s in QUOTAS},
        split_strategy="V8b historical corpus pinned; new wording and place pools; globally deduplicated",
        caveat="Synthetic; shared service/time vocabulary. Historical labels do not annotate previous destinations.")
    (args.out/"corpus_audit.json").write_text(json.dumps(audit,ensure_ascii=False,indent=2)+"\n",encoding="utf-8")
    print(json.dumps(audit,ensure_ascii=False,indent=2))
if __name__=="__main__": main()
