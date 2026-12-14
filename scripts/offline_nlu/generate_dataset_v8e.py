#!/usr/bin/env python3
"""V8e: preserve V8d benchmarks; diversify syntax and stop references."""
import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path
import random
import re
import generate_dataset_v8 as a
import generate_dataset_v8b as b
import generate_dataset_v8c as c
import generate_dataset_v8d as d
from context_numbers_v8e import cardinal, ordinal, parse

SEED=4805
BASELINE_SHA="b9768abc2cc8484be31bc535c543db5f4bf17f4b448f16454c3afa52f58adde7"
ACTIONS,BIO,ROLES,SERVICES=d.ACTIONS,d.BIO,d.ROLES,d.SERVICES
TRAIN=dict.fromkeys(SERVICES,500)|dict(ADD_PLACE=700,REPLACE_DESTINATION=1300,REMOVE_STOP=1000,
    REMOVE_NEXT=350,MOVE_UP=1000,MOVE_DOWN=1000,REJECT=2650)
REPLAY=dict.fromkeys(SERVICES,450)|dict(ADD_PLACE=300,REPLACE_DESTINATION=900,REMOVE_STOP=550,
    REMOVE_NEXT=200,MOVE_UP=450,MOVE_DOWN=450,REJECT=1350)
SUITE=d.SUITE.copy()
HISTORICAL={**{s:s for s in d.HISTORICAL.values()},"validation":"v8d_validation",
    "blind":"v8d_blind","manual":"v8d_manual"}
QUOTAS={"train":TRAIN,"validation":SUITE,"blind":SUITE,
        **{s:SUITE for s in HISTORICAL.values() if s not in ("regression","v8d_manual")}}
PLACES={
 "train":list(dict.fromkeys(d.PLACES["train"]+["Vietri sul Mare","Nocera Inferiore","Cava de' Tirreni",
    "Sant'Agata de' Goti","Marina di Camerota","Casal Velino","Piano","Sesto","Fermo","Ora",
    "Via dei Mille 24 a Napoli","Piazza del Campo a Siena","Via dell'Indipendenza 5 a Bologna"])),
 "validation":["Bosa","Alghero","Stintino","Castelsardo","Sedini","Nulvi","Osilo","Sorso",
    "Sennori","Ittiri","Uri","Olmedo","Putifigari","Villanova Monteleone","Monteleone Rocca Doria",
    "Padria","Pozzomaggiore","Cossoine","Giave","Bonorva","Macomer","Sindia","Suni",
    "Tinnura","Flussio","Magomadas","Via Roma 15 a Sassari","Piazza Italia a Ozieri"],
 "blind":["Erice","Valderice","Custonaci","San Vito Lo Capo","Buseto Palizzolo","Calatafimi Segesta",
    "Alcamo","Castellammare del Golfo","Scopello","Partinico","Balestrate","Trappeto",
    "Cinisi","Terrasini","Carini","Capaci","Isola delle Femmine","Monreale","Piana degli Albanesi",
    "San Giuseppe Jato","San Cipirello","Camporeale","Salaparuta","Poggioreale","Gibellina",
    "Santa Ninfa","Via Fardella 20 a Trapani","Piazza della Repubblica a Marsala"]
}
# Whole service utterances, not unnatural substitution of "fare benzina" after "cerca".
SERVICE_FORMS={
"train":{
 "STOP_COFFEE":["Mi berrei qualcosa al bar{T}{B}","Mi andrebbe proprio un espresso{T}{B}","Pausa per un cappuccino{T}{B}",
    "Ci prendiamo un caffè{T}{B}?","Fammi trovare una caffetteria{T}{B}","Ci sta un caffè{T}{B}"],
 "STOP_FUEL":["Mi sa che devo fare il pieno{T}{B}","Cerchiamo un benzinaio{T}{B}","Rifornimento di carburante{T}{B}",
    "Ci serve un distributore{T}{B}","Mi fermerei a fare benzina{T}{B}","Prevedi il pieno alla moto{T}{B}"],
 "STOP_FOOD":["Mi è venuta fame, ci fermiamo a mangiare{T}{B}","Vorrei mettere qualcosa sotto i denti{T}{B}",
    "Una trattoria per il pranzo{T}{B}","Mi fermerei a tavola{T}{B}","Cerchiamo un posto per mangiare{T}{B}",
    "Una pausa per mangiare qualcosa{T}{B}"],
 "STOP_VIEWPOINT":["Mi fermerei a guardare il panorama{T}{B}","Ci facciamo una foto da un belvedere{T}{B}?",
    "Mi trovi un punto da cui vedere il panorama{T}{B}","Vorrei una terrazza panoramica{T}{B}",
    "Fermiamoci in un punto panoramico{T}{B}","Metti una pausa per ammirare il paesaggio{T}{B}"]},
"validation":{
 "STOP_COFFEE":["Facciamo un salto al bar per un caffè{T}{B}","Un cappuccino lungo il giro{T}{B}",
    "Mi andrebbe un espresso{T}{B}","Vorrei prendermi un caffè{T}{B}"],
 "STOP_FUEL":["Per la moto ci vuole carburante{T}{B}","Metti in conto una sosta per il pieno{T}{B}",
    "Mi occorrerebbe un benzinaio{T}{B}","Facciamo rifornimento{T}{B}"],
 "STOP_FOOD":["Mi farebbe comodo una pausa per pranzare{T}{B}","Un posticino dove mangiare{T}{B}",
    "Cercami una trattoria{T}{B}","Vorrei sedermi a mangiare{T}{B}"],
 "STOP_VIEWPOINT":["Una pausa per goderci il panorama{T}{B}","Cercami una terrazza con vista{T}{B}",
    "Mi piacerebbe un belvedere lungo il giro{T}{B}","Vorrei fare foto da un punto panoramico{T}{B}"]},
"blind":{
 "STOP_COFFEE":["Ho proprio bisogno di un caffè{T}{B}","Mi farei volentieri un cappuccino{T}{B}",
    "Troviamo un posto per l'espresso{T}{B}","Una sosta al bar per prendere un caffè{T}{B}"],
 "STOP_FUEL":["La moto ha bisogno di benzina{T}{B}","Mi cerchi dove fare il pieno{T}{B}?",
    "Metti una pausa per rifornirci{T}{B}","Individua un distributore di carburante{T}{B}"],
 "STOP_FOOD":["Ci sediamo a tavola per pranzo{T}{B}?","Un posto dove fermarci a mangiare{T}{B}",
    "Per il pranzo trovami un locale{T}{B}","Prevedi una pausa per mangiare{T}{B}"],
 "STOP_VIEWPOINT":["Per fare una foto al paesaggio vorrei un belvedere{T}{B}",
    "Ci cerchiamo un posto panoramico{T}{B}?","Facciamo una fermata in un posto con vista{T}{B}",
    "Un punto da cui ammirare il paesaggio{T}{B}"]}}
FORMS={
"train":{
 "ADD_PLACE":["Non cambiare l'arrivo, inserisci {P} come tappa","Mantieni la destinazione e aggiungi una fermata a {P}",
    "Aggiungi {P} alle tappe ma conserva la meta","Prima di finire mi piacerebbe passare anche da {P}",
    "La meta lasciala uguale, metti {P} come fermata intermedia","{P} la voglio aggiungere al giro come sosta",
    "Vorrei fare una fermata in più proprio a {P}","Nel giro metterei una tappa anche a {P}",
    "Passiamo per {P} senza sostituire il punto finale","Inserisci nel percorso una visita intermedia a {P}",
    "Aggiungi una fermata anche in località {P}","Aggiungi una deviazione verso {P} e poi continua verso l'arrivo",
    "Non toccare le altre tappe, aggiungi una sosta a {P}","Prima della destinazione passa anche da {P}"],
 "REPLACE_DESTINATION":["Mantieni tutte le tappe ma cambia la meta in {P}","Non toccare le fermate, imposta come arrivo {P}",
    "Conserva le soste e sostituisci la destinazione con {P}","Scegli {P} come punto finale, non cambiare le tappe",
    "Da adesso la meta è fissata in località {P}","Per l'arrivo scegli ora {P}",
    "Il punto conclusivo diventa {P}, niente altro cambia","Metti come destinazione a questo punto {P}",
    "Sposta la destinazione prevista a {Q} verso {P}","Il punto finale a {Q} non va più bene, scegli {P}",
    "Non più a {Q}, concludi il viaggio a {P}","La nuova meta è {P} anziché {Q}",
    "Il punto finale sarà {P} invece di quello a {Q}","La destinazione cambia da {Q} alla località {P}",
    "L'arrivo a {Q} sostituiscilo con quello a {P}","Preferisco come meta {P} al posto di {Q}",
    "Mantieni le tappe e cambia l'arrivo da {Q} a {P}","Da ora in poi il punto d'arrivo del giro è {P}"],
 "REMOVE_STOP":["La fermata di {L} la eliminerei","Quella tappa a {L} la puoi cancellare",
    "Di {L} come fermata facciamo a meno","La sosta a {L} non la facciamo più",
    "Togli la {O} tappa","La {O} fermata non mi interessa più","Elimina la {O} delle soste",
    "La tappa {R} cancellala","Rimuovi la fermata {R} dal viaggio","Non facciamo più la tappa {R}",
    "Mantieni la meta ma togli la tappa {R}","Elimina la sosta {I} e lascia le altre",
    "Dalla lista cancella la tappa {R}","La {O} delle tappe va esclusa","Non occorre più la fermata a {L}"],
 "REMOVE_NEXT":["La fermata subito davanti a noi la salterei","Vai oltre quella che stiamo per raggiungere",
    "La prima tappa ancora da visitare non farla","Quella prossima sosta non la facciamo",
    "Lascia perdere la prima fermata che dobbiamo ancora raggiungere","Mantieni l'arrivo ma salta la prima tappa rimasta",
    "La prossima delle soste previste va tolta","Saltiamo quella che ci attende subito",
    "Procedi senza fare la prima tappa non ancora visitata","Non raggiungere la fermata subito successiva",
    "Eliminiamo la prima delle fermate ancora in programma","Il prossimo punto di sosta non ci serve più",
    "Continuiamo oltre la prima fermata da effettuare","Rinuncia alla prossima tappa da fare",
    "La fermata imminente saltala","Vai avanti senza la prossima delle tappe",
    "La prima sosta ancora da raggiungere non la voglio fare","Annulla la fermata che viene ora",
    "Mantieni la meta e salta la sosta imminente","Togli la fermata che dobbiamo raggiungere adesso"],
 "MOVE_UP":["La {O} tappa portala una posizione più in alto","Sposta la {O} fermata su di una riga",
    "La fermata {R} falla un posto prima","Fai salire di una posizione la tappa {R}",
    "La {O} delle tappe deve precedere quella che ora la precede","Anticipa di un posto la fermata {R}",
    "Scambia la tappa {R} con quella immediatamente sopra","Porta la {O} sosta al posto precedente",
    "La tappa {I} deve salire di una sola posizione","La {O} fermata va fatta un posto prima",
    "Non toccare l'arrivo, sposta la tappa {R} in alto di un posto","La fermata {R} mettila prima della sua precedente"],
 "MOVE_DOWN":["La {O} tappa portala una posizione più in basso","Sposta la {O} fermata giù di una riga",
    "La fermata {R} falla un posto dopo","Fai scendere di una posizione la tappa {R}",
    "La {O} delle tappe deve seguire quella che ora la segue","Posticipa di un posto la fermata {R}",
    "Scambia la tappa {R} con quella immediatamente sotto","Porta la {O} sosta al posto successivo",
    "La tappa {I} deve scendere di una sola posizione","La {O} fermata va fatta un posto dopo",
    "Non toccare l'arrivo, sposta la tappa {R} in basso di un posto","La fermata {R} mettila dopo la sua successiva"],
 "REJECT":["Conserviamo come meta {P} e non scegliamo {Q}","Mantieni {P} nell'elenco delle soste",
    "Conserva la meta a {P}, non andare a {Q}","L'arrivo rimane {P} e non va cambiato in {Q}",
    "Tieni {P} come fermata, non aggiungerla una seconda volta","Lascia {P} fra le tappe già previste",
    "Non cambiare l'arrivo a {P}","La meta di {P} resta quella che abbiamo scelto",
    "Mantieni la tappa a {L}","Non cancellare la fermata a {L}","La tappa {R} rimane nella sua posizione",
    "La {O} fermata deve restare al suo posto","Non spostare la tappa {R}","Non togliere la {O} delle soste",
    "Non far salire la fermata {R}","Non far scendere la fermata {R}","Non anticipare la {O} fermata",
    "Non posticipare la {O} tappa","La fermata {R} non deve cambiare posizione",
    "Mi dai informazioni turistiche su {P}?","Raccontami qualcosa di interessante su {P}",
    "Dove si trova {P}?","Che cosa posso vedere a {P}?","Mi interessa sapere com'è {P}",
    "Partiamo con un nuovo viaggio diretto a {P}","Avvia da qui un percorso per {P}",
    "Portami a {P} senza altre tappe","Non fare una tappa a {P}","Non inserire {P} nel giro",
    "Non voglio cambiare l'arrivo in {P}","Forse aggiungeremo {P}, non decido ancora",
    "Non cerchiamo una sosta per {S}{T}","Lascia perdere l'idea di {S}{T}",
    "Pianifica una sosta per {S} e una distinta per {S2}{T}","Prima {S}, poi una fermata per {S2}{T}",
    "Trova {S} tra -11 minuti{B}","Cerca {S} fra meno nove minuti{B}",
    "Organizza {S} fra 4,5 km{B}","Prevedi {S} fra 999 minuti{B}",
    "Sposta la tappa {R} di tre posizioni verso l'alto","Elimina la tappa {R} e aggiungi {P}",
    "Sposta la tappa numero 0 di un posto","Rimuovi la tappa numero -4",
    "Posticipa la fermata numero 100","Non saltare la fermata che viene adesso"]
},
"validation":{
 "ADD_PLACE":["Lascia l'arrivo invariato e fai una tappa supplementare a {P}",
    "Mi piacerebbe che {P} entrasse nella lista delle fermate","Vorrei un passaggio in più per {P} prima della meta"],
 "REPLACE_DESTINATION":["Conserva le soste, da questo istante il punto d'arrivo è {P}",
    "Non termina più a {Q}, il giro deve concludersi a {P}","Come punto conclusivo adesso scegli {P}"],
 "REMOVE_STOP":["La fermata {R} toglila dalla lista","La {O} sosta non è più necessaria","La tappa a {L} va cancellata"],
 "REMOVE_NEXT":["La sosta che dobbiamo fare immediatamente è da saltare","Tralasciamo la prima tappa ancora in programma",
    "La prima fermata rimasta eliminala","Non facciamo quella che viene per prima nel giro"],
 "MOVE_UP":["La {O} tappa deve risalire di una posizione","Scambia la fermata {R} con quella che adesso la precede"],
 "MOVE_DOWN":["La {O} tappa deve scendere di una posizione","Scambia la fermata {R} con quella che adesso la segue"],
 "REJECT":["La meta a {Q} va mantenuta senza sostituirla con {P}","Conserviamo {P} tra le fermate già presenti",
    "La {O} tappa deve mantenere la posizione","Non spostare verso l'alto la fermata {R}",
    "Vorrei notizie sulla località {P}","Fai partire un viaggio nuovo verso {P}",
    "Pianifica due fermate distinte per {S} e {S2}{T}","Non voglio una sosta per {S}{T}",
    "Trova {S} fra −17 minuti{B}"]
},
"blind":{
 "ADD_PLACE":["Il punto finale non cambiarlo, metti una tappa in più a {P}",
    "Fra le fermate intermedie vorrei includere proprio {P}","Prima dell'arrivo facciamo una deviazione passando per {P}"],
 "REPLACE_DESTINATION":["Le tappe restano quelle previste, imposta come nuovo arrivo {P}",
    "Il giro deve finire a {P} e non nella destinazione precedente a {Q}","Da questo momento il punto finale diventa {P}"],
 "REMOVE_STOP":["La sosta di {L} la puoi levare dal giro","Non facciamo più la {O} tappa","La fermata {R} va rimossa"],
 "REMOVE_NEXT":["Vai avanti omettendo la prima fermata ancora da effettuare","Non ci serve quella che viene subito dopo nel giro",
    "La sosta che ci attende adesso saltala","Rinunciamo alla prima tappa che resta in programma"],
 "MOVE_UP":["Alza di una riga la {O} delle fermate","La tappa {R} va eseguita un posto prima della posizione attuale"],
 "MOVE_DOWN":["Abbassa di una riga la {O} delle fermate","La tappa {R} va eseguita un posto dopo la posizione attuale"],
 "REJECT":["Continuiamo ad avere {Q} come arrivo, non impostare {P}","Lascia la sosta a {P} esattamente tra le tappe previste",
    "La fermata {R} deve restare al posto attuale","La {O} tappa non va anticipata",
    "Mi piacerebbe conoscere la storia di {P}","Guidami a {P} con un itinerario completamente nuovo",
    "Mi servono due pause, una per {S} e l'altra per {S2}{T}","Accantona la proposta di fermarsi per {S}{T}",
    "Organizza {S} tra -19 minuti{B}"]
}}
FRAMES={
 "train":["{}","Per favore: {}","Moto Chat: {}","Ascolta: {}","Per questo giro: {}","Una cosa: {}",
          "Ti chiedo: {}","Per piacere: {}","Per il viaggio: {}","Ho deciso: {}","Sul tragitto: {}","Ecco la modifica: {}"],
 "validation":["{}","Se puoi: {}","Per il percorso di oggi: {}"],
 "blind":["{}","Gentilmente: {}","Per il tragitto attuale: {}"]
}
PAIRS=[
 ("MOVE_UP","MOVE_DOWN","La {O} tappa falla salire di un posto","La {O} tappa falla scendere di un posto",120),
 ("MOVE_UP","REJECT","Anticipa di una posizione la tappa {R}","Non anticipare di una posizione la tappa {R}",80),
 ("MOVE_DOWN","REJECT","Posticipa di una posizione la tappa {R}","Non posticipare di una posizione la tappa {R}",80),
 ("REMOVE_STOP","REJECT","La {O} fermata deve sparire dal giro","La {O} fermata deve restare nel giro",100),
 ("ADD_PLACE","REJECT","Aggiungi {P} tra le fermate, mantieni l'arrivo","Mantieni {P} tra le fermate già presenti, non aggiungerla",100),
 ("REPLACE_DESTINATION","REJECT","Mantieni le tappe e imposta {P} come arrivo invece di {Q}","Mantieni {Q} come arrivo, non scegliere {P}",100),
 ("ADD_PLACE","REJECT","Prima dell'arrivo includi {P} come tappa","Vorrei avere informazioni su {P}",80),
 ("REMOVE_NEXT","REJECT","Ometti la prima fermata ancora da effettuare","Non omettere la prima fermata ancora da effettuare",10)
]
ALIASES={"C":"STOP_COFFEE","F":"STOP_FUEL","E":"STOP_FOOD","V":"STOP_VIEWPOINT","A":"ADD_PLACE",
    "R":"REPLACE_DESTINATION","D":"REMOVE_STOP","S":"REMOVE_NEXT","U":"MOVE_UP","W":"MOVE_DOWN","X":"REJECT"}
SPAN={"T":"STOP_TIME","D":"STOP_DISTANCE","H":"STOP_HALF","U":"STOP_SOON","M":"MAX_EXTRA_TIME",
      "K":"MAX_EXTRA_DISTANCE","P":"PLACE","Q":"PREVIOUS_PLACE","N":"STOP_NAME","I":"STOP_NUMBER"}

def manual_rows():
    result=[]
    path=Path(__file__).with_name("v8e_manual.txt")
    for line in path.read_text(encoding="utf-8").splitlines():
        if not line.strip(): continue
        label,body=line.split("|",1)
        parts=[]; pos=0
        for m in re.finditer(r"\[\[([A-Z]):([^\]]+)\]\]",body):
            parts.extend([a.fragment(body[pos:m.start()]),a.fragment(m[2],SPAN[m[1]])])
            pos=m.end()
        parts.append(a.fragment(body[pos:]))
        text,entities=a.join(*parts)
        assert "[[" not in text and "]]" not in text
        result.append(dict(id=f"v8e-manual-{len(result)}",split="manual",family="manual-authored",
            text=text,action=ALIASES[label],entities=entities))
    assert len(result)==200
    return result

def render(template,rng,action,split):
    kind=action if action in SERVICES else rng.choice(list(SERVICES))
    other=rng.choice([k for k in SERVICES if k!=kind])
    p,q=rng.sample(PLACES[split],2)
    loc=rng.choice(PLACES[split])
    # Bias to common small indices; include higher numbers and grammatical ordinals.
    n=rng.randint(1,32) if rng.random()<.8 else rng.randint(33,99)
    number=rng.choice([str(n),cardinal(n)])
    ord_value=rng.choice([ordinal(n),ordinal(n),str(n)+"ª"])
    reference=a.join(a.fragment(rng.choice(["numero ","n. ","n° ","nº ","num. "])),
                     a.fragment(number,"STOP_NUMBER"))
    slots={"S":a.fragment(rng.choice(SERVICES[kind])),"S2":a.fragment(rng.choice(SERVICES[other])),
        "T":a.timing(rng),"B":a.budget(rng),"P":a.fragment(p,"PLACE"),
        "Q":a.fragment(q,"PREVIOUS_PLACE" if action=="REPLACE_DESTINATION" else None),
        "L":a.fragment(loc,"STOP_NAME"),"I":a.fragment(number,"STOP_NUMBER"),
        "O":a.fragment(ord_value,"STOP_NUMBER"),"R":reference}
    parts=[]; pos=0
    for m in re.finditer(r"\{([A-Z0-9]+)\}",template):
        parts.extend([a.fragment(template[pos:m.start()]),slots[m[1]]]); pos=m.end()
    parts.append(a.fragment(template[pos:]))
    text,entities=a.join(*parts)
    if action=="REJECT": entities=[]
    if rng.random()<.6: text,entities=b.stt(text,entities)
    return text,entities

def validate(rows):
    assert len({r["id"] for r in rows})==len(rows)
    assert len({a.key(r["text"]) for r in rows})==len(rows)
    expected={(s,act):n for s,q in QUOTAS.items() for act,n in q.items()}
    expected["regression","STOP_COFFEE"]=4
    expected.update({("v8d_manual",act):n for act,n in Counter(r[0] for r in d.MANUAL).items()})
    expected.update({("manual",act):n for act,n in Counter(r["action"] for r in manual_rows()).items()})
    assert Counter((r["split"],r["action"]) for r in rows)==expected
    for r in rows:
        last,roles=0,[]
        for e in sorted(r["entities"],key=lambda e:e["start"]):
            assert e["role"] in ROLES and last<=e["start"]<e["end"]<=len(r["text"])
            assert r["text"][e["start"]:e["end"]]==e["text"]
            last=e["end"]; roles.append(e["role"])
            if r["id"].startswith("v8e-") and e["role"]=="STOP_NUMBER":
                assert parse(e["text"]) is not None,(r["text"],e)
        act=r["action"]; assert act in ACTIONS
        if act in SERVICES:
            assert len(roles)==len(set(roles)) and sum(x.startswith("STOP_") for x in roles)<=1
            assert set(roles)<=set(ROLES[:6])
        elif act=="REPLACE_DESTINATION":
            assert roles.count("PLACE")==1 and roles.count("PREVIOUS_PLACE")<=1 and len(roles)<=2
            assert set(roles)<={"PLACE","PREVIOUS_PLACE"}
        elif act=="ADD_PLACE": assert roles==["PLACE"]
        elif act=="REMOVE_STOP": assert roles in (["STOP_NAME"],["STOP_NUMBER"])
        elif act in ("MOVE_UP","MOVE_DOWN"): assert roles==["STOP_NUMBER"]
        else: assert not roles
    previous={a.key(p) for source in (b.PLACES,c.PLACES,d.PLACES) for pool in source.values() for p in pool}
    train={a.key(p) for p in PLACES["train"]}
    val={a.key(p) for p in PLACES["validation"]}
    blind={a.key(p) for p in PLACES["blind"]}
    assert not (val & (train|previous|blind) or blind & (train|previous))

def build():
    baseline=d.build()
    actual=hashlib.sha256(b.canonical(baseline)).hexdigest()
    if actual!=BASELINE_SHA: raise ValueError(f"V8d corpus mismatch: {actual}; expected {BASELINE_SHA}")
    rng=random.Random(SEED)
    seen={a.key(r["text"]) for r in baseline}
    rows=[dict(r,split=HISTORICAL[r["split"]]) for r in baseline if r["split"]!="train"]
    for r in manual_rows():
        k=a.key(r["text"])
        assert k not in seen,("manual collision",r["text"])
        seen.add(k); rows.append(r)
    for act,n in REPLAY.items():
        pool=[r for r in baseline if r["split"]=="train" and r["action"]==act]
        assert len(pool)>=n
        rows.extend(r.copy() for r in rng.sample(pool,n))
    counts=Counter((r["split"],r["action"]) for r in rows)
    def append(s,act,text,entities,family):
        rows.append(dict(id=f"v8e-{s}-{act}-{counts[s,act]}",split=s,family=family,
            text=text,action=act,entities=entities))
        counts[s,act]+=1; seen.add(a.key(text))
    for idx,(left,right,x,y,target) in enumerate(PAIRS):
        made=0
        for attempt in range(20000):
            if made==target: break
            frame=FRAMES["train"][attempt%len(FRAMES["train"])]
            seed=rng.randrange(2**32)
            t1,e1=render(frame.format(x),random.Random(seed),left,"train")
            t2,e2=render(frame.format(y),random.Random(seed),right,"train")
            k1,k2=a.key(t1),a.key(t2)
            if k1==k2 or k1 in seen or k2 in seen: continue
            family=f"v8e/train/contrast/{idx}/{made}"
            append("train",left,t1,e1,family); append("train",right,t2,e2,family)
            made+=1
        if made!=target: raise RuntimeError(f"contrast {idx}: {made}/{target}")
    for s in ("train","validation","blind"):
        for act,target in QUOTAS[s].items():
            if counts[s,act]>target: raise ValueError(f"quota exceeded {s}/{act}")
            if counts[s,act]==target: continue
            forms=SERVICE_FORMS[s][act] if act in SERVICES else FORMS[s][act]
            for attempt in range(100000):
                if counts[s,act]==target: break
                idx=attempt%len(forms)
                frame=FRAMES[s][(attempt//len(forms))%len(FRAMES[s])]
                template=forms[idx]
                text,entities=render(frame.format(template),rng,act,s)
                if a.key(text) in seen: continue
                for literal in re.findall(r"(?<!\w)[-−]\d+|\d+[,.]\d+",template):
                    assert literal in text,(template,text)
                append(s,act,text,entities,f"v8e/{s}/{act}/{idx}")
            if counts[s,act]!=target: raise RuntimeError(f"quota {s}/{act}: {counts[s,act]}/{target}")
    validate(rows)
    frozen={r["id"]:dict(r,split=HISTORICAL[r["split"]]) for r in baseline if r["split"]!="train"}
    actual={r["id"]:r for r in rows if r["split"] in HISTORICAL.values()}
    assert actual==frozen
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
        role_counts={s:dict(Counter(e["role"] for r in rows if r["split"]==s for e in r["entities"])) for s in list(QUOTAS)+["manual","v8d_manual","regression"]},
        split_strategy="Frozen V8d benchmarks; 200 individually authored challenge utterances (not speech); new synthetic validation/blind; exact normalized dedup",
        caveat="Manual authored by the experiment author; shared vocabulary and near paraphrases are possible. No real voice dataset.")
    (args.out/"corpus_audit.json").write_text(json.dumps(audit,ensure_ascii=False,indent=2)+"\n",encoding="utf-8")
    print(json.dumps(audit,ensure_ascii=False,indent=2))
if __name__=="__main__": main()
