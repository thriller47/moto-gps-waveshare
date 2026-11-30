#!/usr/bin/env python3
"""V6 fresh training; deterministic stratified augmentation and separate novel validation."""
import json, random, sys, tempfile
from pathlib import Path
from collections import Counter
from generate_dataset_v4 import build as build_v4
from validate_dataset import validate
from stt_normalize import normalize_row, normalized_key, signature, self_test
ROOT=Path(__file__).resolve().parent
def read(p): return [json.loads(l) for l in p.read_text(encoding="utf-8").splitlines()]
def norm(t): return " ".join(t.casefold().split())
def build(out):
    with tempfile.TemporaryDirectory() as tmp:
        p=Path(tmp)/"v4.jsonl"; build_v4(p); base=read(p)
    self_test()
    rows=[r for r in base if r["split"]!="train"]
    forbidden={normalized_key(r["text"]) for r in rows}
    forbidden.update(normalized_key(r["text"]) for p in (ROOT/"dataset_v2.jsonl",ROOT/"blind_v5.jsonl") for r in read(p))
    # V2 training is inherited by v4: only exclude held-out v2 phrases, not its training rows.
    forbidden={normalized_key(r["text"]) for r in rows+read(ROOT/"blind_v5.jsonl")+[r for r in read(ROOT/"dataset_v2.jsonl") if r["split"]!="train"]}
    seen=set(forbidden)
    inherited={}; conflicts=set(); dropped=0
    for raw in [r for r in base if r["split"]=="train"]+read(ROOT/"user_train_v51.jsonl"):
        r=normalize_row(raw); k=r["text"]
        if k in forbidden: dropped+=1; continue
        if k in inherited:
            if signature(r)!=signature(inherited[k]): conflicts.add(k)
            dropped+=1; continue
        inherited[k]=r
    for k in conflicts: inherited.pop(k); dropped+=1
    rows.extend(inherited.values()); seen.update(inherited); seen.update(conflicts)
    print("Normalized inherited train:",len(inherited),"dropped:",dropped,"conflicting keys:",len(conflicts))
    rng=random.Random(4706)
    cities=["Cuneo","Bra","Alba","Fermo","Prato","Nove","Ora","Chiusa","Ala","Potenza","La Spezia","Narni","Vasto","Bastardo","Paperino","Strada in Chianti","Cava de' Tirreni","Ponte di Legno","Passo di Giau","Colle del Lys","Passo del Faiallo","Lago di Viverone","Santo Stefano Belbo","Borgo San Dalmazzo","San Giorgio a Cremano","Fossano","Dronero","Saluzzo","Pinerolo","Susa","Acqui Terme","Finale Ligure","Savona","Ventimiglia","Ceva","Sampeyre","Entracque","Nizza Monferrato","Torino","Asti","Ivrea","Chivasso","Rivoli","Chieri","Savigliano","Busca","Boves","Limone Piemonte","Garessio","Ormea","Cortemilia","Dogliani","Cherasco","Racconigi","Sommariva del Bosco","Caraglio","Peveragno","Bagnasco","Roburent","Vicoforte","Castelnuovo Don Bosco","Sant'Anna di Vinadio","Colle della Maddalena","Passo del Turchino","Saint-Raphaël","Sestri Levante","Rapallo","Camogli","Recco","Varazze","Spotorno","Noli","Albenga","Andora","Diano Marina","Bordighera","Sanremo","Imperia","Ovada","Gavi","Tortona","Novi Ligure","Bubbio","Canelli","Costigliole d'Asti","Moncalvo","Cocconato","Montà","Govone","Neive","Barbaresco","Barolo","La Morra","Monforte d'Alba","Serralunga d'Alba"]
    novel=["Orvieto","Spoleto","Norcia","Amatrice","Sulmona","Scanno","Pescocostanzo","Roccaraso","Penne","Atri","Guardiagrele","Lanciano","Atessa","Termini Imerese","Cefalù","Castelbuono","Petralia Sottana","Nicosia","Sperlinga","Troina","Randazzo","Bronte","Linguaglossa","Zafferana Etnea","Aci Castello","Aci Trezza","Sambuca di Sicilia","Menfi","Sciacca","Bivona"]
    point=["POINT_TO_POINT","CURVY_LOW","ASPHALT_ONLY"]
    nearby=["NEARBY_SERVICE","CURVY_LOW","ASPHALT_ONLY"]
    loop=["ROUND_TRIP","CURVY_MEDIUM","ASPHALT_ONLY"]
    services=[("un bar","BAR"),("un albergo","HOTEL"),("una trattoria","RESTAURANT"),("un distributore","FUEL"),("un caffè","CAFE"),("un locale per bere","BAR"),("una camera","HOTEL"),("un posto per pranzare","RESTAURANT"),("una pompa di benzina","FUEL"),("un posto per colazione","CAFE")]
    tourist=[("un castello","CASTELLO"),("un museo","MUSEO"),("un lago","LAGO"),("un belvedere","BELVEDERE"),("un parco","PARCO"),("una cascata","CASCATA"),("una vetta","VETTA"),("una spiaggia","SPIAGGIA"),("un giardino","GIARDINO"),("una riserva naturale","RISERVA"),("un monumento","MONUMENTO"),("delle rovine","ROVINE"),("un sito archeologico","ARCHEOLOGIA"),("delle terme naturali","TERME_NATURALI"),("un'attrazione","ATTRAZIONE")]
    def add(parts,tags,family,split,target):
        text=""; entities=[]
        for part in parts:
            if isinstance(part,str): text+=part
            else:
                role,value=part; start=len(text); text+=value
                entities.append(dict(role=role,start=start,end=len(text),text=value))
        row=dict(id=f"v6-{split}-{family}-{len(target)}",group=f"v6-{split}-{family}",split=split,text=text,tags=tags,entities=entities)
        k=normalized_key(text)
        if k in seen or k in forbidden: return False
        if split=="train": row=normalize_row(row)
        seen.add(k); target.append(row)
        return True
    def fill(family,n,pool,split,target):
        made=0
        for i in range(n*200):
            a,b,c,e=rng.sample(pool,4)
            if i%4==0: a,b,c,e=(x.lower() for x in (a,b,c,e))
            d,w,z,r=("DESTINATION",a),("WAYPOINT",b),("WAYPOINT",c),("REJECTED_LOCATION",c)
            dur=("DURATION",rng.choice(["45 minuti","due ore","un'ora e mezza","90 minuti","tre ore","mezz'ora","120 minuti","un quarto d'ora"]))
            x,y=rng.sample(services,2)
            if x[1]==y[1]: continue
            poi=["POI_"+x[1]]; svc=poi+["SERVICE_ALONG_ROUTE"]
            noun,t=rng.choice(tourist)
            street=lambda city: rng.choice(["via Roma","via della Pace","via XX Settembre","piazza Garibaldi","corso Italia","via del Ponte","via dei Mille","viale della Libertà","vicolo del Forno","via delle Acacie"])+rng.choice([" "," 7 a ",", "," 12/B, "," 5 bis "," 23 "])+city
            if family=="single":
                forms=[(["Portami a ",d],point),(["Senti, mi accompagni a ",d," che ho un appuntamento?"],point),(["Come destinazione metti ",d],point),(["Vorrei arrivare proprio a ",d,", il paese intendo"],point),(["Andiamo a ",d," poi chiamo mio fratello"],point),(["Mi serve un percorso fino a ",d," grazie"],point),(["Ehi navigatore, direzione ",d],point),(["Allora eh voglio andare a ",d],point),(["La mia meta di oggi è ",d],point),(["Fino a ",d," senza fermarci a parlare"],point),(["Mi aspettano a ",d," mi ci porti?"],point),(["Dai facciamo ",d," per oggi"],point),(["Imposta l'arrivo a ",d," non partire ancora"],point),(["Mi porti nel comune di ",d],point),(["Devo raggiungere ",d," per lavoro"],point),(["Ci vediamo a ",d," portamici"],point),(["Portami a ",d,", non ho bisogno di soste"],point),(["Per favore fammi arrivare a ",d],point),(["Ho deciso: destinazione ",d],point),(["Vado a ",d," mi fai il percorso?"],point)]
                if split=="validation": forms=[(["Ci sarebbe da raggiungere ",d," oggi"],point),(["Mi aspettano proprio dalle parti di ",d,", ci arriviamo?"],point)]
            elif family=="order":
                forms=[(["Facciamo una puntata a ",w," e arriviamo a ",d],point),(["La destinazione è ",d," ma prima facciamo un salto a ",w],point),(["In ordine ",w,", ",z,", poi fino a ",d],point),(["Prima ",w," poi ",z," infine ",d],point),(["Per arrivare a ",d," passa da ",w," e da ",z],point),(["Fermiamoci a ",w," per salutare un amico e poi ",d],point),(["Non siamo ancora a ",d,", prima raggiungi ",w],point),(["Il traguardo è ",d,"; tappa intermedia ",w],point),(["Una sosta a ",w," prima di raggiungere ",d],point),(["Facciamo ",w," poi ",z," e come meta finale ",d],point),(["Da ",w," voglio proseguire verso ",d," ma prima passiamoci"],point),(["Mi porti a ",d," passando prima per ",w],point)]
                if split=="validation": forms=[(["Prima di concludere a ",d," facciamo due deviazioni, ",w," e ",z],point),(["Una visita veloce a ",w," ci sta, la meta resta ",d],point)]
            elif family=="address":
                d,w=("DESTINATION",street(a)),("WAYPOINT",street(b))
                forms=[(["Portami in ",d],point),(["Vai in ",d," passando da ",w],point),(["Prima ",w,", poi ",d],point),(["Arriviamo in ",d," dopo una sosta in ",w],point),(["L'indirizzo preciso è ",d," non dividerlo"],point),(["In ordine: ",w,", ",z,", arrivo ",d],point),(["Mi accompagni fino a ",d,"?"],point),(["Imposta ",d," per favore"],point),(["Prima ci fermiamo in ",w," a salutare un amico poi ",d],point),(["Destinazione ",d," via ",w],point)]
                if split=="validation": forms=[(["Il portone che cerco è in ",d,"; facciamo prima una deviazione per ",w],point),(["Mi lasci davanti a ",d," quando arriviamo?"],point)]
            elif family=="reject":
                forms=[(["Al posto di ",r," raggiungiamo ",d],point),(["Cambia programma, niente ",r,", andiamo a ",d],point),(["Avevo in mente ",r," ma preferisco ",d],point),(["Non ",r," scusa volevo dire ",d],point),(["Arrivo ",d,", passa da ",w,", escludi ",r," dalle tappe"],point),(["Annulla la tappa a ",r,"; meta ",d],point),(["Sostituisci ",r," con ",d],point),(["La meta è ",d," mica ",r],point),(["Non fermarti a ",r," ma fai tappa a ",w," e arriva a ",d],point),(["No aspetta ",r," non va bene, meglio ",d],point),(["Invece di ",r," facciamo ",d],point),(["Andiamo a ",d," senza passare per ",r],point)]
                if split=="validation": forms=[(["Togli dalla lista ",r,"; concludiamo a ",d],point),(["Ho cambiato parere su ",r,", la scelta finale è ",d],point)]
            elif family=="service":
                forms=[(["Mi serve ",x[0]," non ",y[0]," qui vicino"],nearby+poi),(["Niente ",y[0],", trovami ",x[0]," nei dintorni"],nearby+poi),(["Durante il viaggio verso ",d," cerca ",x[0]],point+svc),(["A metà del percorso per ",d," mi serve ",x[0]],point+svc+["MIDPOINT"]),(["Prima di arrivare a ",d," cerca ",x[0]," vicino a ",("STOP_LOCATION",b)],point+svc),(["A ",d," voglio ",x[0]," non ",y[0]],point+poi),(["Portami a ",d," e lungo la strada cerca ",x[0],", non ",y[0]],point+svc),(["Passa da ",w," e poi a ",d,", cerchiamo ",x[0]," lungo il tragitto"],point+svc),(["Trova ",x[0]," dalle parti di ",("STOP_LOCATION",b)," andando a ",d],point+svc)]
                if split=="validation": forms=[(["Quello che mi occorre è ",x[0],", lasciamo perdere ",y[0]," nei dintorni"],nearby+poi),(["Per il viaggio a ",d," programmami una pausa in zona ",("STOP_LOCATION",b)," dove trovare ",x[0]],point+svc)]
            elif family=="preference":
                forms=[(["Pioggia o sole fa lo stesso, portami a ",d],point),(["Verso ",d," scegli una strada dove non ci bagniamo"],point+["AVOID_BAD_WEATHER"]),(["Non mi importa se piove, andiamo a ",d],point),(["Portami a ",d," anche sotto la pioggia via ",w],point),(["Solo strade asfaltate fino a ",d],point),(["Va bene anche lo sterrato fino a ",d],point[:-1]),(["Niente autostrade per ",d],point+["AVOID_HIGHWAYS"]),(["Verso ",d," l'autostrada va bene"],point),(["Per ",d," voglio tante curve e tornanti"],["POINT_TO_POINT","CURVY_HIGH","ASPHALT_ONLY","PREFER_HAIRPINS"]),(["Per ",d," poche curve grazie"],point),(["Fino a ",d," un po' di curve ma senza esagerare"],["POINT_TO_POINT","CURVY_MEDIUM","ASPHALT_ONLY"]),(["Verso ",d," autostrada solo se risparmio ",dur],point+["AVOID_HIGHWAYS","HIGHWAY_THRESHOLD"])]
                if split=="validation": forms=[(["Non cambiare itinerario per qualche goccia, raggiungiamo ",d],point),(["Per arrivare a ",d," restiamo possibilmente asciutti"],point+["AVOID_BAD_WEATHER"]),(["Fino a ",d," non disdegno una strada bianca"],point[:-1])]
            elif family=="tourism":
                forms=[(["Vorrei vedere ",noun," durante il viaggio fino a ",d],point+["TOURIST_"+t]),(["Andando a ",d," fammi scoprire ",noun],point+["TOURIST_"+t]),(["Sulla strada verso ",d," cerca ",noun],point+["TOURIST_"+t]),(["Mi interessa visitare ",noun," prima di arrivare a ",d],point+["TOURIST_"+t]),(["Passando da ",w," verso ",d," vorrei vedere ",noun],point+["TOURIST_"+t])]
                if split=="validation": forms=[(["Mi piacerebbe includere ",noun," nell'itinerario che finisce a ",d],point+["TOURIST_"+t])]
            elif family=="loop":
                forms=[(["Un giro di ",dur," con ritorno qui via ",w],loop),(["Facciamo un anello di ",dur," passando da ",w],loop),(["Tornami al punto di partenza entro ",dur," senza autostrade via ",w],loop+["AVOID_HIGHWAYS"]),(["Giretto di ",dur," con molte curve e rientro qui passando da ",w],["ROUND_TRIP","CURVY_HIGH","ASPHALT_ONLY"]),(["Partenza e arrivo qui, ",dur,", via ",w],loop),(["Un anello di ",dur," con sosta a ",("STOP_LOCATION",b)," per trovare ",x[0]],loop+svc),(["Giro di ",dur," restando all'asciutto e tornando qui via ",w],loop+["AVOID_BAD_WEATHER"])]
                if split=="validation": forms=[(["Riportami dove siamo adesso dopo ",dur," facendo un salto a ",w],loop)]
            else:
                forms=[(["Ieri sono stato a ",a],["NO_ACTION"]),(["Non partire, sto parlando di ",a],["NO_ACTION"]),(["Ho già trovato un albergo a ",a],["NO_ACTION"]),(["Non occorre navigare fino a ",a],["NO_ACTION"]),(["Mi piace ricordare il giro tra ",a," e ",b],["NO_ACTION"]),(["A ",a," pioveva ieri"],["NO_ACTION"]),(["Non cercare benzina, ho fatto il pieno a ",a],["NO_ACTION"]),(["Fermo, non avviare il viaggio a ",a],["NO_ACTION"]),(["Mio fratello vive a ",a," ma resto qui"],["NO_ACTION"]),(["Ho letto di un castello vicino a ",a],["NO_ACTION"])]
                if split=="validation": forms=[(["Non impostare niente, ti dicevo soltanto che conosco ",a],["NO_ACTION"])]
            parts,tags=forms[i%len(forms)]
            # Spoken filler variety; punctuation/case alone never creates a new training example.
            prefix=["","senti ","allora ","per favore ","ehi ","oh ","dai "][(i//13)%7]
            if prefix: parts=[prefix]+parts
            if add(parts,tags,family,split,target): made+=1
            if made==n: break
        if made!=n: raise RuntimeError(f"Exhausted {split}/{family}: {made}/{n}")
    quotas={"single":1800,"order":1700,"address":1200,"reject":1200,"service":1000,"preference":1000,"tourism":600,"loop":500,"noaction":480}
    assert sum(quotas.values())==9480
    quotas["order"]+=5520-len(inherited)
    for family,n in quotas.items(): fill(family,n,cities,"train",rows)
    novel_rows=[]
    for family in quotas: fill(family,50,novel,"validation",novel_rows)
    out.parent.mkdir(parents=True,exist_ok=True)
    data="".join(json.dumps(r,ensure_ascii=False)+"\n" for r in rows)
    # Novel validation is separate: never influences checkpoint selection.
    novel_data="".join(json.dumps(r,ensure_ascii=False)+"\n" for r in novel_rows)
    stt_rows=[normalize_row(r) for r in rows if r["split"]=="validation"]
    stt_data="".join(json.dumps(r,ensure_ascii=False)+"\n" for r in stt_rows)
    assert all(r["text"]==normalized_key(r["text"]) for r in rows if r["split"]=="train")
    with tempfile.TemporaryDirectory(dir=out.parent) as tmp:
        p=Path(tmp)/"dataset.jsonl"; p.write_text(data,encoding="utf-8")
        counts=validate(ROOT/"schema_v3.json",p)
        assert counts=={"train":15000,"validation":400,"regression":5},counts
        combined=Path(tmp)/"combined.jsonl"; combined.write_text(data+novel_data,encoding="utf-8")
        assert validate(ROOT/"schema_v3.json",combined)=={"train":15000,"validation":850,"regression":5}
        npath=out.parent/"novel.jsonl"
        for path,content in [(out,data),(npath,novel_data),(out.parent/"stt.jsonl",stt_data)]:
            if path.exists() and path.read_text(encoding="utf-8")!=content: raise RuntimeError("Dataset changed; choose new work directory")
        p.replace(out)
        candidate=Path(tmp)/"novel.jsonl"; candidate.write_text(novel_data,encoding="utf-8"); candidate.replace(npath)
        candidate=Path(tmp)/"stt.jsonl"; candidate.write_text(stt_data,encoding="utf-8"); candidate.replace(out.parent/"stt.jsonl")
    print("V6",counts,"novel validation",len(novel_rows),"new family quotas",quotas)
if __name__=="__main__": build(Path(sys.argv[1]))
