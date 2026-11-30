#!/usr/bin/env python3
"""Build a contrastive extension without training on the observed v2 validation."""
import json
import random
from pathlib import Path
from validate_dataset import validate
import re
import tempfile
from generate_dataset_v3 import build as build_v3
ROOT=Path(__file__).resolve().parent
def build(out):
    with tempfile.TemporaryDirectory() as tmp:
        path=Path(tmp)/"v3.jsonl"
        build_v3(path)
        base=[json.loads(l) for l in path.read_text(encoding="utf-8").splitlines()]
    rows=[r for r in base if r["split"] in ("train","regression")]
    patterns=[
        r"^Non andare a (.+?), portami a ",
        r"^Andiamo a (.+?), anzi no, a ",
        r"^Annulla (.+?), la meta giusta è ",
        r"^Non voglio fermarmi a (.+?), vai direttamente a ",
        r"^Volevo (.+?), ho cambiato idea, scegli ",
        r", ma non passando da (.+)$",
        r"^Non a (.+?), vai a ",
        r"^Non voglio passare per (.+?), vai a ",
    ]
    repaired=0
    for row in rows:
        if row["split"]!="train" or "NO_ACTION" in row["tags"]: continue
        if not row["id"].startswith("v2-"): continue
        for pattern in patterns:
            m=re.search(pattern,row["text"])
            if not m: continue
            a,b=m.span(1)
            if any(a<e["end"] and b>e["start"] for e in row["entities"]):
                raise ValueError("Rejected span overlaps active span: "+row["id"])
            row["entities"].append(dict(role="REJECTED_LOCATION",start=a,end=b,text=row["text"][a:b]))
            row["entities"].sort(key=lambda e:e["start"])
            repaired+=1
            break
    print("Reannotated inherited rejected locations:",repaired)
    if repaired<100: raise RuntimeError("Too few inherited negations repaired")
    seen={" ".join(r["text"].casefold().split()) for r in base}
    seen.update(" ".join(json.loads(l)["text"].casefold().split()) for l in (ROOT/"dataset_v2.jsonl").read_text(encoding="utf-8").splitlines())
    rng=random.Random(4704)
    point=["POINT_TO_POINT","CURVY_LOW","ASPHALT_ONLY"]
    loop=["ROUND_TRIP","CURVY_MEDIUM","ASPHALT_ONLY"]
    pools={
      "train":["Cuneo","Alba","Bra","Torino","Fossano","San Michele Mondovì","Borgo San Dalmazzo","Passo del Faiallo","Colle di Tenda","Lago di Viverone","Saint-Raphaël","Santo Stefano Belbo","Susa","Acqui Terme","Finale Ligure","Dronero","Ventimiglia","Pinerolo","Savona","Saluzzo","Asti","Genova","Ceva","Sampeyre","Entracque","Passo del Turchino","Colle del Lys","Nizza Monferrato"],
      "validation":["Matera","Ostuni","Cisternino","Locorotondo","Castel del Monte","Gravina in Puglia","Lago di San Giuliano","Maratea","Castelmezzano","Pietrapertosa","Lauria","Melfi","Venosa","Tricarico","Montescaglioso","Polignano a Mare","Santa Maria di Leuca","Nardò","Otranto","Gallipoli","Martina Franca","Alberobello","Passo della Sentinella","Monte Vulture"]}
    services=[("prendere un caffè","CAFE"),("fare benzina","FUEL"),("pranzare","RESTAURANT"),("dormire","HOTEL"),("bere qualcosa","BAR")]
    def ent(role,value): return (role,value)
    def add(split,family,parts,tags):
        text=""; spans=[]
        for p in parts:
            if isinstance(p,str): text+=p
            else:
                role,value=p
                spans.append(dict(role=role,start=len(text),end=len(text)+len(value),text=value))
                text+=value
        k=" ".join(text.casefold().split())
        if k in seen: return False
        seen.add(k)
        rows.append(dict(id=f"v4-{split}-{len(rows)}",group=f"v4-{split}-{family}",split=split,text=text,tags=tags,entities=spans))
        return True
    for split,pool in pools.items():
        v=split=="validation"
        for family,n in [("order",360),("reject",480),("service",360),("loop",160),("preference",240),("noaction",100),("address",300)]:
            if v: n=n//5
            made=0
            for i in range(n*100):
                a,b,c=rng.sample(pool,3)
                d,w,z,r=ent("DESTINATION",a),ent("WAYPOINT",b),ent("WAYPOINT",c),ent("REJECTED_LOCATION",c)
                stop=ent("STOP_LOCATION",b)
                action,poi=services[i%5]
                service=["POI_"+poi,"SERVICE_ALONG_ROUTE"]
                dur=ent("DURATION",rng.choice(["45 minuti","due ore","un'ora e mezza","tre ore","90 minuti"]))
                if family=="address":
                    streets=["via Roma","via del Ponte","piazza Garibaldi","corso Francia"] if not v else ["via dei Tigli","piazza del Popolo","viale dei Pini","vicolo del Forno"]
                    addr=lambda city: rng.choice(streets)+rng.choice([" "," 12 a "," 8/A, "," 5 bis "])+city
                    d,w=ent("DESTINATION",addr(a)),ent("WAYPOINT",addr(b))
                if family in ("order","address"):
                    forms=[([ "La meta è ",d,", ma prima devo passare in ",w],point),(["Prima raggiungi ",w,", da lì prosegui verso ",d],point),(["Arrivo a ",d," dopo una tappa a ",w],point),(["Fai sosta in ",w," quindi raggiungi ",d],point),(["Con meta ",d,", inserisci ",w," prima di ",z],point)] if not v else [(["Mi fermi a ",w," prima di condurmi a ",d,"?"],point),(["Il mio arrivo sarà ",d,"; nel frattempo passa da ",w],point),(["Tocchiamo ",w," e poi raggiungiamo la meta ",d],point)]
                elif family=="reject":
                    forms=[(["Invece di andare a ",r," dirigiti a ",d],point),(["Non fermarti in ",r,", ma in ",w,", con arrivo a ",d],point),(["La meta non è ",r,", è ",d],point),(["Vai a ",d," passando da ",w,", non da ",r],point),(["Avevo detto ",r,", anzi portami a ",d],point)] if not v else [(["Scarta ",r," e scegli come arrivo ",d],point),(["Non intendevo ",r,": voglio arrivare a ",d],point),(["Tappa a ",w,", arrivo a ",d,", lascia perdere ",r],point)]
                elif family=="service":
                    forms=[(["Per ",action," la sosta deve essere a ",stop,", poi arriviamo a ",d],point+service),(["Nel tragitto fino a ",d," trova un posto per ",action," in zona ",stop],point+service),(["Andiamo a ",d," passando da ",w," e prima facciamo una pausa per ",action],point+service),(["Giro di ",dur," con sosta a ",stop," per ",action],loop+service),(["Per arrivare a ",d," a metà strada vorrei ",action],point+service+["MIDPOINT"])] if not v else [(["Prima di giungere a ",d," vorrei ",action," nei pressi di ",stop],point+service),(["Fino a ",d," con una pausa per ",action," a metà del tragitto"],point+service+["MIDPOINT"]),(["Torniamo al via in ",dur," e a ",stop," fermiamoci per ",action],loop+service)]
                elif family=="loop":
                    forms=[(["Tornando qui dopo ",dur," passa per ",w],loop),(["Vorrei tornare qui entro ",dur," senza autostrade, attraverso ",w],loop+["AVOID_HIGHWAYS"]),(["Imposta un anello che duri al massimo ",dur," e passi per ",w],loop),(["Un giro di ",dur," restando all'asciutto e passando da ",w],loop+["AVOID_BAD_WEATHER"])] if not v else [(["Rientriamo al punto iniziale in ",dur," passando da ",w],loop),(["Partenza e arrivo qui, durata ",dur,", via ",w],loop)]
                elif family=="preference":
                    forms=[(["Arriviamo a ",d," anche se piove, passando da ",w],point),(["Fino a ",d," vanno bene anche le strade bianche passando per ",w],point[:-1]),(["Portami a ",d," al riparo dal maltempo via ",w],point+["AVOID_BAD_WEATHER"]),(["Per ",d," va bene un itinerario turistico con sosta a ",w],["POINT_TO_POINT","CURVY_MEDIUM","ASPHALT_ONLY"]),(["Per ",d," voglio molte curve passando da ",w],["POINT_TO_POINT","CURVY_HIGH","ASPHALT_ONLY"])] if not v else [(["Non evitare la pioggia, raggiungi ",d," via ",w],point),(["Accetto anche fondo non asfaltato per arrivare a ",d," via ",w],point[:-1]),(["Cerchiamo di non bagnarci andando a ",d," via ",w],point+["AVOID_BAD_WEATHER"])]
                else:
                    forms=[(["Ho già fatto benzina a ",a],["NO_ACTION"]),(["Non voglio partire per ",a],["NO_ACTION"]),(["Ho mangiato bene a ",a],["NO_ACTION"]),(["La moto è parcheggiata a ",a],["NO_ACTION"])] if not v else [(["Ieri ho visitato ",a," in moto"],["NO_ACTION"]),(["Mi piace il panorama vicino a ",a],["NO_ACTION"]),(["Non occorre cercare un hotel a ",a],["NO_ACTION"])]
                if not v:
                    if family in ("order","address"):
                        forms += [
                            (["Mi fermi a ",w," prima di condurmi a ",d,"?"],point),
                            (["Facciamo ",w," e ",z," nell'ordine, destinazione conclusiva ",d],point),
                            (["La prima sosta sarà ",w,", la seconda ",z,", il traguardo ",d],point),
                            (["Da qui vai prima a ",w,"; l'arrivo è ",d],point),
                            (["Tocchiamo ",w," e poi raggiungiamo la meta ",d],point),
                            (["Prima ",w,", poi ",z,", infine ",d,"!"],point)]
                    elif family=="reject":
                        forms += [
                            (["Scarta ",r," e scegli come arrivo ",d],point),
                            (["Non intendevo ",r,": voglio arrivare a ",d],point),
                            (["Tappa a ",w,", arrivo a ",d,", lascia perdere ",r],point),
                            (["A ",r," non ci voglio andare, preferisco ",d],point),
                            (["Non passare per ",r,"; prima ",w," e alla fine ",d],point),
                            (["Mi sono sbagliato: il traguardo non è ",r,", è ",d],point),
                            (["Evita ",r,", passa da ",w," e portami a ",d],point),
                            (["Destinazione ",d,", niente tappa a ",r,", per favore"],point)]
                    elif family=="service":
                        forms += [
                            (["Una pausa per ",action," quando avremo percorso metà della strada per ",d],point+service+["MIDPOINT"]),
                            (["A metà del viaggio verso ",d," fermiamoci per ",action],point+service+["MIDPOINT"]),
                            (["Prima di giungere a ",d," vorrei ",action," nei pressi di ",stop],point+service),
                            (["Fermati a ",w," e poi vai a ",d,"; a metà strada vorrei ",action],point+service+["MIDPOINT"])]
                    elif family=="preference":
                        forms += [
                            (["Accetto anche fondo non asfaltato per arrivare a ",d," via ",w],point[:-1]),
                            (["Cerchiamo di non bagnarci andando a ",d," via ",w],point+["AVOID_BAD_WEATHER"]),
                            (["Non evitare la pioggia, raggiungi ",d," via ",w],point),
                            (["Solo asfalto e niente pioggia, portami a ",d],point+["AVOID_BAD_WEATHER"]),
                            (["Anche sterrato va bene, ma niente autostrada fino a ",d],point[:-1]+["AVOID_HIGHWAYS"])]
                    elif family=="noaction":
                        forms += [
                            (["Non impostare itinerari, sto soltanto guardando le foto di ",a],["NO_ACTION"]),
                            (["La settimana scorsa ho incontrato un amico a ",a],["NO_ACTION"]),
                            (["Ho già prenotato la camera a ",a,", non cercare altro"],["NO_ACTION"]),
                            (["Non avviare nulla, il viaggio a ",a," è rimandato"],["NO_ACTION"]),
                            (["Mi ricordo quella gita da ",a," a ",b],["NO_ACTION"]),
                            (["Ieri ho fatto un giro tra ",a," e ",b],["NO_ACTION"]),
                            (["Il mio amico abita a ",a,", ma oggi resto a casa"],["NO_ACTION"]),
                            (["Ho letto un articolo sulle strade vicino a ",a],["NO_ACTION"])]
                    elif family=="loop":
                        forms += [(["Organizza un anello di ",dur," restando all'asciutto e fermandoci per ",action],loop+service+["AVOID_BAD_WEATHER"])]
                else:
                    if family in ("order","address"):
                        forms=[(["Prima una puntata a ",w,", poi la destinazione sarà ",d,"."],point),(["La fine del viaggio è ",d,", facendo prima un salto a ",w],point),(["In ordine: ",w,", ",z,", ultima fermata ",d],point)]
                    elif family=="reject":
                        forms=[(["A ",r," proprio no, la meta stavolta è ",d],point),(["Cambia programma: al posto di ",r," raggiungiamo ",d],point),(["Arriviamo a ",d," facendo tappa a ",w,", escludi ",r," dalle tappe"],point)]
                    elif family=="service":
                        forms=[(["Quando siamo a metà del cammino per ",d," ci serve un posto per ",action],point+service+["MIDPOINT"]),(["Prima dell'arrivo a ",d," cerchiamo dove ",action," dalle parti di ",stop],point+service)]
                    elif family=="noaction":
                        forms=[(["Non organizzare viaggi, ti racconto solo di ",a],["NO_ACTION"]),(["Ricordi quando siamo stati a ",a," e ",b,"?"],["NO_ACTION"]),(["Ho già sistemato la moto a ",a],["NO_ACTION"])]
                    elif family=="preference":
                        forms=[(["Non mi dà fastidio lo sterrato, verso ",d," passando per ",w],point[:-1]),(["Verso ",d," via ",w," scegli strade dove non ci bagniamo"],point+["AVOID_BAD_WEATHER"]),(["Pioggia o sole non cambia nulla, andiamo a ",d],point)]
                parts,tags=forms[(i//5 if family=="service" else i)%len(forms)]
                if add(split,family,parts,tags): made+=1
                if made==n: break
            if made!=n: raise RuntimeError(f"Exhausted {split}/{family}: {made}/{n}")
    out.parent.mkdir(parents=True,exist_ok=True)
    data="".join(json.dumps(r,ensure_ascii=False)+"\n" for r in rows)
    if out.exists() and out.read_text(encoding="utf-8")!=data:
        raise RuntimeError("Dataset changed; choose another work directory")
    # Validate before publishing so a failed generation cannot leave a bad dataset.
    with tempfile.TemporaryDirectory(dir=out.parent) as tmp:
        candidate=Path(tmp)/"dataset.jsonl"
        candidate.write_text(data,encoding="utf-8")
        counts=validate(ROOT/"schema_v3.json",candidate)
        if counts!={"train":5500,"validation":400,"regression":5}:
            raise RuntimeError(f"Unexpected counts: {counts}")
        candidate.replace(out)
    print(counts)
if __name__=="__main__":
    import sys
    build(Path(sys.argv[1]))
