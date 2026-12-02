#!/usr/bin/env python3
"""Build a contrastive extension without training on the observed v2 validation."""
import json
import random
from pathlib import Path
from validate_dataset import validate
ROOT=Path(__file__).resolve().parent
def build(out):
    base=[json.loads(l) for l in (ROOT/"dataset_v2.jsonl").read_text(encoding="utf-8").splitlines()]
    rows=[r for r in base if r["split"]=="train" or r["split"]=="regression"]
    seen={" ".join(r["text"].casefold().split()) for r in base}
    rng=random.Random(4703)
    point=["POINT_TO_POINT","CURVY_LOW","ASPHALT_ONLY"]
    loop=["ROUND_TRIP","CURVY_MEDIUM","ASPHALT_ONLY"]
    pools={
      "train":["Cuneo","Alba","Bra","Torino","Fossano","San Michele Mondovì","Borgo San Dalmazzo","Passo del Faiallo","Colle di Tenda","Lago di Viverone","Saint-Raphaël","Santo Stefano Belbo","Susa","Acqui Terme","Finale Ligure","Dronero","Ventimiglia","Pinerolo","Savona","Saluzzo","Asti","Genova","Ceva","Sampeyre","Entracque","Passo del Turchino","Colle del Lys","Nizza Monferrato"],
      "validation":["Gubbio","Spoleto","Castiglione del Lago","San Quirico d'Orcia","Montepulciano","Pienza","Bagno Vignoni","Città della Pieve","Passo della Futa","Passo della Raticosa","Lago Trasimeno","Siena","Arezzo","Volterra","Cortona","Todi","Assisi","Orvieto","Radicofani","Monte Amiata","San Gimignano","Borgo San Lorenzo","Scarperia","Greve in Chianti"]}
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
        rows.append(dict(id=f"v3-{split}-{len(rows)}",group=f"v3-{split}-{family}",split=split,text=text,tags=tags,entities=spans))
        return True
    for split,pool in pools.items():
        v=split=="validation"
        for family,n in [("order",180),("reject",240),("service",180),("loop",100),("preference",120),("noaction",80),("address",200)]:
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
                parts,tags=forms[(i//5 if family=="service" else i)%len(forms)]
                if add(split,family,parts,tags): made+=1
                if made==n: break
            if made!=n: raise RuntimeError(f"Exhausted {split}/{family}: {made}/{n}")
    out.parent.mkdir(parents=True,exist_ok=True)
    data="".join(json.dumps(r,ensure_ascii=False)+"\n" for r in rows)
    if out.exists() and out.read_text(encoding="utf-8")!=data:
        raise RuntimeError("Dataset changed; choose another work directory")
    out.write_text(data,encoding="utf-8")
    print(validate(ROOT/"schema_v3.json",out))
if __name__=="__main__":
    import sys
    build(Path(sys.argv[1]))
