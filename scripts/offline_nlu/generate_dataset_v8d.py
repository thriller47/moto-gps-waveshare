#!/usr/bin/env python3
"""V8d: targeted contrastive corpus; preserve all V8c comparison rows."""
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

SEED=4804
BASELINE_SHA="50a2c7d6ffee28aaa5929be748f03f1c9637e7c469886b6e8e36f178fa681bfb"
ACTIONS,BIO,ROLES,SERVICES=c.ACTIONS,c.BIO,c.ROLES,c.SERVICES
TRAIN=dict.fromkeys(SERVICES,450)|dict(ADD_PLACE=500,REPLACE_DESTINATION=1300,REMOVE_STOP=850,
    REMOVE_NEXT=350,MOVE_UP=800,MOVE_DOWN=800,REJECT=2600)
REPLAY=dict.fromkeys(SERVICES,450)|dict(ADD_PLACE=300,REPLACE_DESTINATION=700,REMOVE_STOP=700,
    REMOVE_NEXT=200,MOVE_UP=350,MOVE_DOWN=350,REJECT=1000)
SUITE=c.SUITE.copy()
HISTORICAL={**{s:s for s in c.HISTORICAL.values()},"validation":"v8c_validation","blind":"v8c_blind"}
QUOTAS={"train":TRAIN,"validation":SUITE,"blind":SUITE,
        **{s:SUITE for s in HISTORICAL.values() if s!="regression"}}
PLACES={
 "train":c.PLACES["train"]+["Vado Ligure","Santo Stefano Belbo","Finale","Prato","Fermo","Novi di Modena",
     "Ora","Sesto","Meta","Piano di Sorrento","Via Nizza 31 a Torino","Piazza della Repubblica a Firenze",
     "Passo della Futa","Passo del Cerreto","Pian delle Fugazze"],
 "validation":["Ascoli Piceno","Offida","Ripatransone","Grottammare","Cupra Marittima","Montalto delle Marche",
     "Amandola","Sarnano","Visso","Ussita","Camerino","Matelica","Fabriano","Sassoferrato","Genga",
     "Serra San Quirico","Jesi","Cingoli","Apiro","Staffolo","Morro d'Alba","Corinaldo","Ostra",
     "Senigallia","Numana","Sirolo","Via Roma 11 a Osimo","Piazza del Popolo a San Severino Marche"],
 "blind":["Castel di Sangro","Roccaraso","Pescocostanzo","Rivisondoli","Sulmona","Pacentro","Scanno",
     "Villalago","Anversa degli Abruzzi","Pettorano sul Gizio","Pescasseroli","Opi","Barrea","Villetta Barrea",
     "Alfedena","Ateleta","Gamberale","Palena","Lama dei Peligni","Guardiagrele","Pretoro",
     "Pennapiedimonte","Caramanico Terme","Sant'Eufemia a Maiella","Popoli","Bussi sul Tirino",
     "Via dei Vestini 16 a Chieti","Piazza Garibaldi a Teramo"]
}
# Preserve shared service vocabulary; wording and locality pools are disjoint.
FORMS={
"train":{
 "ADD_PLACE":["Inserisci {P} senza sostituire l'arrivo","Al giro aggiungi il passaggio da {P}",
     "Considera {P} una tappa in più e non la meta","Vorrei una fermata intermedia a {P}",
     "Portami anche a {P} come tappa","Aggiungi alla lista delle fermate {P}",
     "Fai una deviazione per visitare {P} e poi continua verso la meta","Passiamo da {P} prima dell'arrivo"],
 "REPLACE_DESTINATION":[
     "Il punto finale adesso deve essere {P}","Da qui in avanti l'arrivo sarà {P}",
     "Da questo momento in poi scegli {P} come meta finale","A partire da ora termina il viaggio a {P}",
     "La meta ora diventa {P}","Da ora la destinazione sarà {P}","Adesso l'arrivo è fissato a {P}",
     "In questo momento cambia soltanto la destinazione in {P}","L'arrivo finale da oggi è {P}",
     "La nuova meta a questo punto è {P}","Per terminare il giro scegli {P}",
     "Il punto di arrivo diventa {P} e non più {Q}","Invece di arrivare a {Q} concludi a {P}",
     "Non più arrivo a {Q}: scegli {P} come punto finale","La meta di prima era {Q}, quella nuova è {P}",
     "La destinazione già fissata a {Q} va sostituita con {P}","Come arrivo scegli {P} non {Q}",
     "Concludi il viaggio a {P} piuttosto che a {Q}","Rimpiazza l'arrivo a {Q} con quello a {P}",
     "Scegli {P} per finire il giro al posto di {Q}","Non termina più a {Q}, il giro deve finire a {P}",
     "Imposta la nuova meta {P} lasciando perdere quella di {Q}","L'arrivo passa da {Q} alla località {P}",
     "Sostituisci soltanto la destinazione da {Q} a {P}"],
 "REMOVE_STOP":["La fermata {N} non deve restare in programma","Togli la sosta {N} lasciando tutte le altre",
     "La tappa {N} va esclusa, non mantenuta","Rimuovi solo la fermata {N}","Della tappa {N} facciamo a meno",
     "Non serve conservare la tappa {N}","Cancella dal tragitto la fermata {N}","La tappa {N} non la raggiungeremo"],
 "REMOVE_NEXT":["Oltrepassa la prima fermata non effettuata","Non fare la prima tappa che ci manca",
     "Cancella la fermata immediatamente in programma","La prima delle tappe restanti va saltata",
     "Elimina la sosta che viene per prima","La tappa che stiamo per fare non ci interessa più",
     "Vai oltre la fermata più vicina in programma","Non voglio fermarmi alla prima tappa residua",
     "Salta quella che viene per prima nel tragitto","Rinunciamo alla fermata subito prevista",
     "Non tenere la prima tappa rimasta","Prosegui tralasciando la prima fermata rimanente",
     "Evita la tappa immediatamente in programma","Ometti la sosta che dobbiamo fare adesso",
     "La prima tappa non ancora effettuata non serve","Cancella la sosta che segue nell'itinerario",
     "La prossima fermata non la facciamo","Continua senza la prima tappa ancora da visitare",
     "Escludi la sosta imminente","Salta la prima fermata che resta da fare"],
 "MOVE_UP":["Fai salire di una posizione nell'elenco la fermata {I}","Fai risalire di un posto la tappa {I}",
     "La tappa {I} deve salire di un posto","Fai salire la fermata {I} di una posizione",
     "Alza la tappa {I} di una riga nell'elenco","Metti la fermata {I} una posizione più in alto",
     "Porta la tappa {I} al numero di posizione immediatamente inferiore",
     "La tappa {I} deve venire subito prima di quella che oggi la precede",
     "Scambia nell'elenco la tappa {I} con la sua precedente","Anticipa la fermata {I} di una sola posizione",
     "Metti la fermata {I} un posto prima nella sequenza","Avvicina la tappa {I} all'inizio di un posto"],
 "MOVE_DOWN":["Fai scendere di una posizione nell'elenco la fermata {I}","Fai slittare di un posto verso il basso la tappa {I}",
     "La tappa {I} deve scendere di un posto","Fai scendere la fermata {I} di una posizione",
     "Abbassa la tappa {I} di una riga nell'elenco","Metti la fermata {I} una posizione più in basso",
     "Porta la tappa {I} al numero di posizione immediatamente superiore",
     "La tappa {I} deve venire subito dopo di quella che oggi la segue",
     "Scambia nell'elenco la tappa {I} con la sua successiva","Posticipa la fermata {I} di una sola posizione",
     "Metti la fermata {I} un posto dopo nella sequenza","Allontana la tappa {I} dall'inizio di un posto"],
 "REJECT":[
     "La fermata {N} deve restare tra le tappe","La fermata {N} rimane una sosta prevista",
     "Conserva nell'itinerario la fermata {N}","La tappa {N} resta nella lista",
     "Mantieni {N} come fermata","La tappa {N} non va rimossa","Non escludere la fermata {N} dal giro",
     "La fermata {N} deve continuare a far parte del percorso","Non cancellare dal giro la tappa {N}",
     "La tappa {I} rimane dove si trova","Mantieni la tappa {I} nella posizione che occupa",
     "La fermata {I} deve restare nella posizione attuale","La posizione della tappa {I} resta invariata",
     "Non cambiare la posizione della fermata {I}","La tappa {I} non va spostata",
     "Non alzare né abbassare la fermata {I}","Non far salire la tappa {I} di un posto",
     "Non far scendere la tappa {I} di un posto","Non anticipare e non posticipare la tappa {I}",
     "Vorrei sapere qualcosa su {P}","Mi dai delle informazioni su {P}?",
     "Puoi parlarmi della località {P}?","Raccontami com'è {P}","Che cosa c'è da vedere a {P}?",
     "Dammi notizie su {P}","Quanto dista {P} da qui?","Che tempo è previsto a {P}?",
     "Dimmi dove si trova {P}","Qual è la strada per {P}?","Mi interessano informazioni su {P}",
     "Vorrei conoscere meglio {P}","Portami senza tappe a {P}","Naviga direttamente verso {P}",
     "Partiamo per {P} con un itinerario nuovo","Voglio andare a {P} partendo da qui",
     "Guidami a {P}","Calcola da qui il percorso per {P}","Avvia la navigazione per {P}",
     "Portami a {P} senza fermate intermedie","Inizia un altro viaggio diretto a {P}",
     "Non scegliere una nuova destinazione a {P}","Lascia la meta a {P} com'è",
     "Non passare dalla meta {Q} a {P}","Forse andremo a {P} ma non ora",
     "Non organizzare una pausa per {S}{T}","Lascia perdere la proposta di fermarsi per {S}{T}",
     "Non voglio fare una fermata per {S}{T}","Non cercare posti per {S}{T}",
     "Prevedi una sosta per {S} e poi una distinta per {S2}{T}",
     "Cerca sia un posto per {S} sia uno per {S2}{T}","Fissa due fermate: {S} e {S2}{T}",
     "Aggiungi {P} come tappa e cambia la meta in {Q}","Cerca {S} fra -6 minuti{B}",
     "Prevedi {S} tra meno sette minuti{B}","Organizza {S} tra 0 km{B}",
     "Cerca {S} tra 4,5 km{B}","Cerca {S} tra 2.5 km{B}","Prevedi {S} fra 999 minuti{B}",
     "Non saltare la fermata imminente","Mantieni invariato l'intero itinerario"]
},
"validation":{
 "service":["Sul nostro giro predisponi una pausa per {S}{T}{B}","Prevediamo lungo la strada {S}{T}{B}",
     "Mi trovi un'occasione per {S}{T}{B}?","Organizza durante la marcia una fermata per {S}{T}{B}"],
 "ADD_PLACE":["Nel programma delle fermate includi anche {P}","Vorrei transitare da {P} come tappa supplementare"],
 "REPLACE_DESTINATION":["Da adesso il punto di conclusione è {P}","La destinazione prevista a {Q} lascia il posto a {P}",
     "Terminiamo il viaggio a {P}, non nella località {Q}"],
 "REMOVE_STOP":["Non conserviamo più la fermata {N} nell'elenco","La sosta {N} va cancellata dal piano"],
 "REMOVE_NEXT":["La fermata che viene subito è da omettere","Continuiamo senza la tappa più imminente",
     "Escludi la prima sosta non ancora raggiunta","La prima tappa ancora prevista va saltata"],
 "MOVE_UP":["Fai risalire nell'ordine di una posizione la tappa {I}","Metti la tappa {I} sopra la sua precedente immediata"],
 "MOVE_DOWN":["Fai scendere nell'ordine di una posizione la tappa {I}","Metti la tappa {I} sotto la sua seguente immediata"],
 "REJECT":["La sosta {N} va conservata nel programma","La fermata {I} non deve muoversi dall'attuale posizione",
     "Vorrei una descrizione turistica di {P}","Conducimi a {P} con una nuova navigazione",
     "Non programmare un momento per {S}{T}","Pianifica una pausa per {S} e una distinta per {S2}{T}",
     "Non scegliere {P} come meta al posto di {Q}","Trova {S} tra -13 minuti{B}"]
},
"blind":{
 "service":["Sul tragitto che seguiamo trovami una fermata per {S}{T}{B}","Metti in conto durante il giro {S}{T}{B}",
     "Ci organizziamo con una fermata per {S}{T}{B}?","Individuami lungo il viaggio un'occasione per {S}{T}{B}"],
 "ADD_PLACE":["Voglio inserire nel tragitto un'ulteriore fermata a {P}","Facciamo rientrare {P} fra le soste intermedie"],
 "REPLACE_DESTINATION":["Da questo preciso momento il viaggio finirà a {P}",
     "Non sarà {Q} la meta conclusiva bensì {P}","Il punto d'arrivo che voglio è {P} invece del precedente a {Q}"],
 "REMOVE_STOP":["La fermata {N} non deve più essere una sosta del giro","Rinunciamo a visitare la tappa {N}"],
 "REMOVE_NEXT":["Evitiamo la prima delle fermate non ancora fatte","Procedi oltre la sosta che ci attende per prima",
     "La tappa immediatamente seguente può essere eliminata","Non raggiungiamo la prima tappa residua"],
 "MOVE_UP":["Solleva la fermata {I} di un posto nella lista delle tappe","Scambia la fermata {I} con quella che la precede di un posto"],
 "MOVE_DOWN":["Abbassa la fermata {I} di un posto nella lista delle tappe","Scambia la fermata {I} con quella che la segue di un posto"],
 "REJECT":["La tappa {N} deve continuare a figurare nel programma","La posizione della fermata {I} non deve essere modificata",
     "Mi piacerebbe avere qualche informazione turistica su {P}","Fai partire un nuovo percorso diretto a {P}",
     "Accantoniamo il progetto di una pausa per {S}{T}","Metti in programma due soste per {S} e {S2}{T}",
     "Manteniamo {Q} come arrivo senza scegliere {P}","Organizza {S} fra −14 minuti{B}"]
}}
FRAMES={
 "train":["{}","Per favore: {}","Moto Chat: {}","Ascoltami: {}","Per il percorso: {}","Una richiesta: {}",
          "A proposito del viaggio: {}","Se possibile: {}","Per cortesia: {}","Ecco cosa vorrei: {}",
          "Nel giro in corso: {}","Un'indicazione: {}"],
 "validation":["{}","Ti chiedo: {}","Per il giro di oggi: {}"],
 "blind":["{}","Una cosa: {}","Sul tragitto attuale: {}"]
}
# Same slots and spelling on both sides; no benchmark text is promoted into training.
PAIRS=[
 ("MOVE_UP","MOVE_DOWN","Fai salire di un posto nell'elenco la tappa {I}","Fai scendere di un posto nell'elenco la tappa {I}",100),
 ("MOVE_UP","MOVE_DOWN","Scambia la fermata {I} con la tappa che le sta subito sopra","Scambia la fermata {I} con la tappa che le sta subito sotto",80),
 ("MOVE_UP","REJECT","Solleva di una posizione la tappa {I}","Non sollevare di una posizione la tappa {I}",60),
 ("MOVE_DOWN","REJECT","Abbassa di una posizione la tappa {I}","Non abbassare di una posizione la tappa {I}",60),
 ("REMOVE_STOP","REJECT","La fermata {N} deve uscire dal programma","La fermata {N} deve restare nel programma",100),
 ("ADD_PLACE","REJECT","Vorrei includere {P} tra le tappe","Vorrei informazioni sulla località {P}",80),
 ("ADD_PLACE","REJECT","Portami anche a {P} prima della meta","Portami direttamente a {P} senza tappe",60),
 ("REPLACE_DESTINATION","REJECT","Fissa l'arrivo a {P} invece di {Q}","Non fissare l'arrivo a {P} invece di {Q}",100),
 ("REMOVE_NEXT","REJECT","Tralascia la prima sosta che dobbiamo fare","Non tralasciare la prima sosta che dobbiamo fare",10)
]

# Written individually, not instantiated from templates. Fixed evaluation only.
# These are author-created challenge cases, not real recorded speech.
MANUAL=[
 ("STOP_COFFEE","Mi berrei un caffè fra venti minuti",[("STOP_TIME","venti minuti")]),
 ("STOP_COFFEE","Un bar appena possibile, massimo cinque minuti di deviazione",[("STOP_SOON","appena possibile"),("MAX_EXTRA_TIME","cinque minuti")]),
 ("STOP_COFFEE","Ci fermiamo per un espresso fra 20 km?",[("STOP_DISTANCE","20 km")]),
 ("STOP_FUEL","Fra mezz'ora troviamo un distributore",[("STOP_TIME","mezz'ora")]),
 ("STOP_FUEL","Alla prima occasione utile per fare benzina",[("STOP_SOON","Alla prima occasione utile")]),
 ("STOP_FUEL","Benzina tra 30 km, senza allungare di più di 2 km",[("STOP_DISTANCE","30 km"),("MAX_EXTRA_DISTANCE","2 km")]),
 ("STOP_FOOD","A metà strada mi piacerebbe pranzare",[("STOP_HALF","A metà strada")]),
 ("STOP_FOOD","Trova qualcosa da mangiare fra un'ora",[("STOP_TIME","un'ora")]),
 ("STOP_FOOD","Cerchiamo un ristorante con deviazione massima 5 km",[("MAX_EXTRA_DISTANCE","5 km")]),
 ("STOP_VIEWPOINT","Un belvedere a metà del tragitto sarebbe bello",[("STOP_HALF","a metà del tragitto")]),
 ("STOP_VIEWPOINT","Trova un posto panoramico fra 40 chilometri",[("STOP_DISTANCE","40 chilometri")]),
 ("STOP_VIEWPOINT","Una sosta panoramica appena possibile, massimo 10 minuti e 3 km",[("STOP_SOON","appena possibile"),("MAX_EXTRA_TIME","10 minuti"),("MAX_EXTRA_DISTANCE","3 km")]),
 ("ADD_PLACE","Prima di arrivare facciamo una tappa a Pienza",[("PLACE","Pienza")]),
 ("ADD_PLACE","Vorrei una tappa per visitare Montalcino lungo il tragitto",[("PLACE","Montalcino")]),
 ("ADD_PLACE","Metti fra le fermate anche Bagno Vignoni",[("PLACE","Bagno Vignoni")]),
 ("ADD_PLACE","Passiamo da Via del Corso 24 a Montepulciano ma lasciamo l'arrivo com'è",[("PLACE","Via del Corso 24 a Montepulciano")]),
 ("ADD_PLACE","Non cambiare la meta, aggiungi Castiglione d'Orcia come tappa",[("PLACE","Castiglione d'Orcia")]),
 ("REPLACE_DESTINATION","Basta andare a Radicofani, puntiamo a San Quirico d'Orcia come arrivo",[("PREVIOUS_PLACE","Radicofani"),("PLACE","San Quirico d'Orcia")]),
 ("REPLACE_DESTINATION","Metti l'arrivo a Chiusi invece che a Cetona",[("PLACE","Chiusi"),("PREVIOUS_PLACE","Cetona")]),
 ("REPLACE_DESTINATION","Da ora in poi voglio terminare a Sarteano",[("PLACE","Sarteano")]),
 ("REPLACE_DESTINATION","La meta cambia: non più Pitigliano ma Sorano",[("PREVIOUS_PLACE","Pitigliano"),("PLACE","Sorano")]),
 ("REPLACE_DESTINATION","Non è più previsto l'arrivo a Manciano, chiudiamo il giro a Saturnia",[("PREVIOUS_PLACE","Manciano"),("PLACE","Saturnia")]),
 ("REPLACE_DESTINATION","Ora fai finire il viaggio a Sovana",[("PLACE","Sovana")]),
 ("REPLACE_DESTINATION","Come nuova destinazione imposta il paese di Ora",[("PLACE","Ora")]),
 ("REMOVE_STOP","Non ci serve più la fermata a Arcidosso",[("STOP_NAME","Arcidosso")]),
 ("REMOVE_STOP","Togli la seconda delle tappe",[("STOP_NUMBER","seconda")]),
 ("REMOVE_STOP","Eliminiamo la sosta di Castel del Piano",[("STOP_NAME","Castel del Piano")]),
 ("REMOVE_STOP","Non facciamo più la tappa numero 7",[("STOP_NUMBER","7")]),
 ("REMOVE_STOP","La fermata a Seggiano la cancellerei",[("STOP_NAME","Seggiano")]),
 ("REMOVE_NEXT","Quella che viene adesso la saltiamo",[]),
 ("REMOVE_NEXT","Andiamo avanti senza fare la prima tappa ancora da raggiungere",[]),
 ("REMOVE_NEXT","Lascia perdere la fermata che ci aspetta subito",[]),
 ("MOVE_UP","La tappa numero 6 falla una posizione prima",[("STOP_NUMBER","6")]),
 ("MOVE_UP","Sposta la quarta tappa in alto di una riga",[("STOP_NUMBER","quarta")]),
 ("MOVE_UP","La fermata 9 va scambiata con quella subito sopra nell'elenco",[("STOP_NUMBER","9")]),
 ("MOVE_UP","Anticipa di un posto la fermata numero 12",[("STOP_NUMBER","12")]),
 ("MOVE_DOWN","Fai la tappa numero 6 una posizione più tardi",[("STOP_NUMBER","6")]),
 ("MOVE_DOWN","Sposta la quarta tappa in basso di una riga",[("STOP_NUMBER","quarta")]),
 ("MOVE_DOWN","La fermata 9 va scambiata con quella subito sotto nell'elenco",[("STOP_NUMBER","9")]),
 ("MOVE_DOWN","Posticipa di un posto la fermata numero 12",[("STOP_NUMBER","12")]),
 ("REJECT","Lasciamo la tappa 6 esattamente dov'è",[]),
 ("REJECT","La quarta fermata deve rimanere al suo posto",[]),
 ("REJECT","Non spostare verso l'alto la tappa 12",[]),
 ("REJECT","Non spostare verso il basso la tappa 12",[]),
 ("REJECT","Manteniamo Arcidosso tra le fermate",[]),
 ("REJECT","Non voglio cancellare la sosta di Castel del Piano",[]),
 ("REJECT","Non saltare la tappa che dobbiamo fare adesso",[]),
 ("REJECT","Per il momento non cambiamo l'arrivo a Sarteano",[]),
 ("REJECT","Che cosa posso visitare a Pienza?",[]),
 ("REJECT","Sai raccontarmi qualcosa su Radicofani?",[]),
 ("REJECT","Portami a Montepulciano con un percorso nuovo",[]),
 ("REJECT","Guidami direttamente fino a Cetona",[]),
 ("REJECT","No grazie niente espresso fra venti minuti",[]),
 ("REJECT","Non è necessario cercare benzina in questo momento",[]),
 ("REJECT","Trova un bar tra -4 minuti",[]),
 ("REJECT","Cerca un distributore fra meno otto minuti",[]),
 ("REJECT","Una fermata fra 4,5 chilometri per mangiare",[]),
 ("REJECT","Trova un bar e poi un distributore fra un'ora",[]),
 ("REJECT","Aggiungi Pienza e cambia arrivo in Chiusi",[]),
 ("REJECT","Forse andiamo a Montalcino, vediamo più tardi",[])
]

def render(template,rng,action,split):
    kind=action if action in SERVICES else rng.choice(list(SERVICES))
    other=rng.choice([k for k in SERVICES if k!=kind])
    p,q=rng.sample(list(dict.fromkeys(PLACES[split])),2)
    number=rng.choice(a.NUM)
    n=a.fragment(rng.choice(PLACES[split]),"STOP_NAME") if rng.random()<.5 else a.fragment(number,"STOP_NUMBER")
    slots={"S":a.fragment(rng.choice(SERVICES[kind])),"S2":a.fragment(rng.choice(SERVICES[other])),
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

def manual_rows():
    rows=[]
    for i,(act,text,spans) in enumerate(MANUAL):
        es=[]
        for role,value in spans:
            assert text.count(value)==1,(text,value)
            start=text.index(value)
            es.append(dict(role=role,start=start,end=start+len(value),text=value))
        rows.append(dict(id=f"v8d-manual-{i}",split="manual",family="manual-authored",
            text=text,action=act,entities=sorted(es,key=lambda e:e["start"])))
    return rows

def validate(rows):
    assert len({r["id"] for r in rows})==len(rows)
    assert len({a.key(r["text"]) for r in rows})==len(rows)
    expected={(s,act):n for s,q in QUOTAS.items() for act,n in q.items()}
    expected["regression","STOP_COFFEE"]=4
    expected.update({("manual",act):n for act,n in Counter(r[0] for r in MANUAL).items()})
    assert Counter((r["split"],r["action"]) for r in rows)==expected
    for r in rows:
        last,roles=0,[]
        for e in sorted(r["entities"],key=lambda e:e["start"]):
            assert e["role"] in ROLES and last<=e["start"]<e["end"]<=len(r["text"])
            assert r["text"][e["start"]:e["end"]]==e["text"]
            last=e["end"]; roles.append(e["role"])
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
    previous={a.key(p) for source in (b.PLACES,c.PLACES) for pool in source.values() for p in pool}
    train={a.key(p) for p in PLACES["train"]}
    val={a.key(p) for p in PLACES["validation"]}
    blind={a.key(p) for p in PLACES["blind"]}
    assert not (val & (train|previous|blind) or blind & (train|previous))

def build():
    baseline=c.build()
    actual=hashlib.sha256(b.canonical(baseline)).hexdigest()
    if actual!=BASELINE_SHA: raise ValueError(f"V8c corpus mismatch: {actual}; expected {BASELINE_SHA}")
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
        rows.append(dict(id=f"v8d-{s}-{act}-{counts[s,act]}",split=s,family=family,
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
            family=f"v8d/train/contrast/{idx}/{made}"
            append("train",left,t1,e1,family); append("train",right,t2,e2,family)
            made+=1
        if made!=target: raise RuntimeError(f"contrast {idx}: {made}/{target}")
    for s in ("train","validation","blind"):
        for act,target in QUOTAS[s].items():
            if counts[s,act]>target: raise ValueError(f"quota exceeded {s}/{act}")
            if counts[s,act]==target: continue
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
                append(s,act,text,entities,f"v8d/{s}/{family}/{idx}")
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
        role_counts={s:dict(Counter(e["role"] for r in rows if r["split"]==s for e in r["entities"])) for s in list(QUOTAS)+["manual","regression"]},
        split_strategy="V8c frozen historical rows; new validation/blind wording and locality pools; authored manual challenge suite; globally deduplicated",
        caveat="All suites are synthetic or authored, not independently collected recordings; shared service/time vocabulary.")
    (args.out/"corpus_audit.json").write_text(json.dumps(audit,ensure_ascii=False,indent=2)+"\n",encoding="utf-8")
    print(json.dumps(audit,ensure_ascii=False,indent=2))
if __name__=="__main__": main()
