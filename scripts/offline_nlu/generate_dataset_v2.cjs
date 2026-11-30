#!/usr/bin/env node
// Optional reproducibility tool; Node.js 18+; not needed to train the committed corpus.
const fs=require("node:fs");
const path=require("node:path");
function buildV2(seedRows,schema){
  let state=4702; function rnd(){state=(Math.imul(1664525,state)+1013904223)>>>0;return state/4294967296}
  const pick=a=>a[Math.floor(rnd()*a.length)], span=(role,text)=>({role,text});
  const pools={train:["Torino","Alba","Cuneo","Fossano","Bra","Susa","Savona","Genova","Saluzzo","Peveragno","Limone Piemonte","San Michele Mondovì","Asti","Cherasco","Busca","Ceva","Entracque","Ventimiglia","Carmagnola","Colle della Maddalena","Sestriere","Barcelonnette","Ivrea","Borgo San Dalmazzo","Sanremo","Finale Ligure","Nizza Monferrato","Acqui Terme","Ovada","Novi Ligure","Santa Margherita Ligure","Santo Stefano Belbo","Bagnolo Piemonte","San Damiano d'Asti","Saint-Raphaël","Aix-en-Provence","Colle di Tenda","Passo del Faiallo","Lago di Viverone","Monte Beigua","Diano Marina","Pinerolo","Savigliano","Valdieri","Boves","Manta","Sampeyre","Dronero","Roburent","Prato Nevoso"],
  validation:["Bassano del Grappa","Pieve di Cadore","San Candido","Dobbiaco","Sappada","Auronzo di Cadore","Fiera di Primiero","Cavalese","Canazei","Moena","Passo Pordoi","Passo di Gavia","Passo delle Erbe","Lago d'Iseo","Lago di Molveno","Castelrotto","San Martino di Castrozza","Bressanone","Chiusa","Vipiteno","Ortisei","Brunico","Levico Terme","Arco","Rovereto","Asiago","Marostica","Comelico Superiore","Sesto al Reghena","Tarvisio","Cividale del Friuli","Venzone","Tolmezzo","Gemona del Friuli","San Daniele del Friuli","Vittorio Veneto","Follina","Valdobbiadene","Conegliano","Sacile","Spilimbergo","Grado","Aquileia","Palmanova","Muggia","Duino","Monfalcone","Gorizia","Udine","Pordenone"]};
  const streets={train:["via Roma","via del Ponte","corso Francia","piazza Garibaldi","viale Europa","via XX Settembre","via dei Mille","via San Giovanni","via della Pace","via Dante Alighieri","strada del Bosco","piazza del Mercato","corso Vittorio Emanuele II","vicolo Sant'Anna","via Guglielmo Marconi","via dell'Artigianato","via delle Rose"],validation:["largo dei Gelsi","via delle Acacie","viale della Stazione","piazza dell'Unità","via dei Fabbri","corso Giuseppe Mazzini","strada delle Vigne","vicolo della Torre","via dell'Olmo","piazza San Lorenzo","via don Minzoni","viale della Libertà","via dei Pescatori","via dell'Ospedale"]};
  const services=[
    {tag:"RESTAURANT",noun:["un ristorante","una trattoria","un'osteria"],action:["pranzare","mangiare qualcosa","cenare"],need:["Ho fame","Mi è venuta fame","Vorrei mangiare"]},
    {tag:"BAR",noun:["un bar","un locale per bere","un punto di ristoro"],action:["bere qualcosa","fare un aperitivo","dissetarmi"],need:["Ho sete","Mi serve da bere","Vorrei un aperitivo"]},
    {tag:"CAFE",noun:["una caffetteria","un caffè","un posto per colazione"],action:["prendere un caffè","fare colazione","bere un espresso"],need:["Mi serve un caffè","Ho voglia di un espresso","Non ho fatto colazione"]},
    {tag:"HOTEL",noun:["un hotel","un albergo","un posto per dormire"],action:["pernottare","dormire","trovare una camera"],need:["Sono stanco","Mi serve una camera","Devo trovare da dormire"]},
    {tag:"FUEL",noun:["un distributore","un benzinaio","una stazione di servizio"],action:["fare benzina","rifornirmi","fare il pieno"],need:["Sono in riserva","Ho quasi finito la benzina","Il serbatoio è quasi vuoto"]}];
  const attractions=[["un belvedere","BELVEDERE"],["una vetta","VETTA"],["una cascata","CASCATA"],["un castello","CASTELLO"],["un lago","LAGO"],["una spiaggia","SPIAGGIA"],["delle terme naturali","TERME_NATURALI"],["delle rovine","ROVINE"],["un sito archeologico","ARCHEOLOGIA"],["un monumento","MONUMENTO"],["un museo","MUSEO"],["un parco","PARCO"],["un giardino","GIARDINO"],["una riserva naturale","RISERVA"],["un'attrazione turistica","ATTRAZIONE"]];
  const durations={train:["mezz'ora","45 minuti","un'ora","un'ora e mezza","due ore","tre ore","un'ora e quarantacinque minuti","2 ore e 10 minuti","novanta minuti","quattro ore","un'ora e venti","centoventi minuti"],validation:["50 minuti","un'ora e dieci minuti","2 ore e 25 minuti","settantacinque minuti","un'ora e un quarto","tre ore e mezza","cinque ore","35 minuti","due ore e quaranta"]};
  const point=["POINT_TO_POINT","CURVY_LOW","ASPHALT_ONLY"],loop=["ROUND_TRIP","CURVY_MEDIUM","ASPHALT_ONLY"],near=["NEARBY_SERVICE","CURVY_LOW","ASPHALT_ONLY"];
  const quotas={train:{address:500,ordered:400,service:330,negation:320,tourism:220,loop:200,preferences:220,noaction:176},validation:{address:120,ordered:100,service:90,negation:75,tourism:55,loop:55,preferences:55,noaction:45}};
  const used=new Set(seedRows.map(x=>x.text.toLocaleLowerCase("it").replace(/\s+/g," ").trim()));
  const rows=seedRows.filter(x=>x.split!=="validation").map(x=>({...x}));
  const key=s=>s.toLocaleLowerCase("it").replace(/\s+/g," ").trim();
  function make(parts,tags,split,family,form){
    let text="",entities=[];
    for(const part of parts){if(typeof part==="string"){text+=part;continue}let start=[...text].length;text+=part.text;entities.push({role:part.role,start,end:[...text].length,text:part.text})}
    return {split,group:`v2-${split}-${family}-${form}`,text,tags:[...new Set(tags)],entities};
  }
  function example(split,family,i){
    let v=split==="validation",pool=pools[split],a=pick(pool),b=pick(pool),c=pick(pool);while(b===a)b=pick(pool);while(c===a||c===b)c=pick(pool);
    let d=span("DESTINATION",a),w=span("WAYPOINT",b),w2=span("WAYPOINT",c),stop=span("STOP_LOCATION",b),dur=span("DURATION",pick(durations[split]));
    const srv=services[i%5],other=services[(i%5+1+Math.floor(rnd()*4))%5],noun=pick(srv.noun),action=pick(srv.action),need=pick(srv.need),poi="POI_"+srv.tag;
    const t=attractions[i%attractions.length],t2=attractions[(i%attractions.length+1+Math.floor(rnd()*(attractions.length-1)))%attractions.length];
    const variants=(f)=> f.map(x=>Array.isArray(x[1])&&typeof x[1][0]==="string"&&x[1][0].match(/^(POINT_TO_POINT|ROUND_TRIP|NEARBY_SERVICE|NO_ACTION)$/)?x:[x,point]);
    let forms;
    if(family==="address"){
      const addr=city=>pick(streets[split])+pick([""," 12"," 7 bis"," 42"," 8/A"," 109"," 2B"," 5 rosso"])+pick([" a ",", "," "])+city;
      const x=span("DESTINATION",addr(a)), y=span("WAYPOINT",addr(pick([a,b]))), z=span("WAYPOINT",addr(c));
      forms=variants(v?[
        ["La meta è ",x," e prima mi serve passare in ",y],
        ["Fai sosta in ",y," quindi raggiungi ",x],
        ["Mi accompagni fino a ",x,"?"],
        ["Per favore raggiungiamo ",x," dopo essere passati in ",y],
        ["Partiamo verso ",x," con una deviazione in ",y," e una in ",z],
        ["Prima raggiungi ",y,", da lì prosegui verso ",x]
      ]:[
        ["Andiamo in ",x," passando da ",y],
        ["Portami in ",x],["Destinazione ",x," con tappa in ",y],
        ["Prima in ",y,", poi a ",x],["Passa da ",y," e portami in ",x],
        ["Arriviamo in ",x," dopo aver fatto tappa in ",y],
        ["Voglio andare in ",x," facendo prima una sosta in ",y],
        ["In ",y," ci fermiamo, in ",x," arriviamo"],
        ["Raggiungi ",x," passando nell'ordine da ",y," e ",z],
        ["Mi serve un itinerario per ",x," facendo prima ",y," e poi ",z],
        ["Non in ",addr(b),", portami in ",x],
        ["Vai a ",x," senza fermarti in ",addr(c)]
      ]);
    }else if(family==="ordered"){
      forms=variants(v?[
        ["La prima sosta sarà ",w,", la seconda ",w2,", il traguardo ",d],
        ["Mi fai arrivare a ",d," dopo essere passato per ",w," e ",w2,"?"],
        ["Facciamo ",w," e ",w2," nell'ordine, destinazione conclusiva ",d],
        ["Con meta ",d,", inserisci ",w," prima di ",w2],
        ["Da qui vai prima a ",w,"; l'arrivo è ",d],
        ["Il punto finale è ",d,", ma nel mezzo ci sono ",w," e ",w2]
      ]:[
        ["Prima ",w,", poi ",w2," e infine raggiungiamo ",d],
        ["Portami a ",d," passando per ",w," e ",w2],
        ["Passa prima da ",w,", poi arriviamo a ",d],
        ["Andiamo a ",d," via ",w],
        ["Fermiamoci a ",w," e poi a ",w2,", alla fine andiamo a ",d],
        ["Voglio arrivare a ",d," con tappa a ",w],
        ["Prima ",w,", quindi ",d],
        ["Per ",d," voglio attraversare ",w," e poi ",w2],
        ["Attraversiamo ",w," prima di raggiungere ",d],
        ["La meta è ",d,", tappa uno ",w,", tappa due ",w2],
        ["Destinazione finale ",d," ma passa da ",w],
        ["Voglio fare tappa a ",w,", poi ",w2," e arrivare a ",d],
        ["Passiamo da ",w," per andare a ",d," evitando ",c],
        ["Andiamo a ",d," passando da ",w," e tornando a ",w2]
      ]);
    }else if(family==="service"){
      forms=v?[
        [["Per ",action," la sosta deve essere a ",stop,", poi arriviamo a ",d],point.concat(poi,"SERVICE_ALONG_ROUTE")],
        [["Nel tragitto fino a ",d," individua un posto per ",action," in zona ",stop],point.concat(poi,"SERVICE_ALONG_ROUTE")],
        [["Trova a ",d," ",noun],point.concat(poi)],
        [["Una pausa per ",action," quando avremo percorso metà della strada per ",d],point.concat(poi,"SERVICE_ALONG_ROUTE","MIDPOINT")],
        [["Mi accompagni a ",d," prevedendo di ",action," prima di arrivare"],point.concat(poi,"SERVICE_ALONG_ROUTE")],
        [["Un itinerario circolare di ",dur," con sosta a ",stop," per ",action],loop.concat(poi,"SERVICE_ALONG_ROUTE")],
        [["Mi serve ",noun," nei paraggi"],near.concat(poi)],
        [[need,", accompagnami al posto più vicino per ",action],near.concat(poi)],
        [["Nel nostro anello di ",dur," a metà facciamo una pausa per ",action],loop.concat(poi,"SERVICE_ALONG_ROUTE","MIDPOINT")]
      ]:[
        [["Andiamo a ",d," e fermiamoci per ",action," a ",stop],point.concat(poi,"SERVICE_ALONG_ROUTE")],
        [["Fermiamoci a ",stop," per ",action,", poi andiamo a ",d],point.concat(poi,"SERVICE_ALONG_ROUTE")],
        [["A ",stop," voglio ",action," durante il viaggio verso ",d],point.concat(poi,"SERVICE_ALONG_ROUTE")],
        [["Portami a ",d,", fai una sosta a ",stop," per ",action],point.concat(poi,"SERVICE_ALONG_ROUTE")],
        [["Vado a ",d," e cerco ",noun," a ",stop," lungo il percorso"],point.concat(poi,"SERVICE_ALONG_ROUTE")],
        [["Per arrivare a ",d," fermati a ",stop," dove posso ",action],point.concat(poi,"SERVICE_ALONG_ROUTE")],
        [["Per il viaggio verso ",d," cerchiamo ",noun," lungo il percorso"],point.concat(poi,"SERVICE_ALONG_ROUTE")],
        [["Mi fermerei per ",action," lungo il tragitto verso ",d],point.concat(poi,"SERVICE_ALONG_ROUTE")],
        [["Portami a ",d," e a metà strada vorrei ",action],point.concat(poi,"SERVICE_ALONG_ROUTE","MIDPOINT")],
        [["Andiamo a ",d," con una pausa per ",action," a metà percorso"],point.concat(poi,"SERVICE_ALONG_ROUTE","MIDPOINT")],
        [["Cerco ",noun," a ",d],point.concat(poi)],
        [["A ",d," fammi trovare ",noun],point.concat(poi)],
        [["Facciamo un giro di ",dur," e fermiamoci a ",stop," per ",action],loop.concat(poi,"SERVICE_ALONG_ROUTE")],
        [["Per un giro di ",dur," facciamo una sosta a metà strada per ",action],loop.concat(poi,"SERVICE_ALONG_ROUTE","MIDPOINT")],
        [[need,", troviamo ",noun," qui vicino"],near.concat(poi)],
        [["Dove posso ",action," nelle vicinanze?"],near.concat(poi)]
      ];
    }else if(family==="negation"){
      forms=v?[
        [["Lascia perdere ",b,", la destinazione che voglio è ",d],point],
        [["Non passare per ",b,"; prima ",w2," e alla fine ",d],point],
        [["Invece di andare a ",b," dirigiti a ",d],point],
        [["Il posto che mi serve è ",noun,", non ",pick(other.noun)," qui vicino"],near.concat(poi)],
        [["A ",d," voglio ",noun,", non ",pick(other.noun)],point.concat(poi)],
        [["Non è il caso di fare un giro a ",a],["NO_ACTION"]],
        [["Non fermarti in ",b,", ma in ",w2,", con arrivo a ",d],point],
        [["Mi sono sbagliato: il traguardo non è ",b,", è ",d],point]
      ]:[
        [["Non andare a ",b,", portami a ",d],point],
        [["Andiamo a ",b,", anzi no, a ",d],point],
        [["Annulla ",b,", la meta giusta è ",d],point],
        [["Non voglio fermarmi a ",b,", vai direttamente a ",d],point],
        [["Volevo ",b,", ho cambiato idea, scegli ",d],point],
        [["Portami a ",d,", ma non passando da ",b],point],
        [["Non a ",b,", vai a ",d," passando da ",w2],point],
        [["Non voglio ",pick(other.noun),", portami a ",noun," vicino"],near.concat(poi)],
        [["Cerca ",noun," qui vicino e non ",pick(other.noun)],near.concat(poi)],
        [["A ",d," non cerco ",pick(other.noun),", mi serve ",noun],point.concat(poi)],
        [["Andiamo a ",d," e non voglio ",pick(other.noun),", preferisco ",action," a ",stop],point.concat(poi,"SERVICE_ALONG_ROUTE")],
        [["Non portarmi a ",a,", non voglio partire"],["NO_ACTION"]],
        [["Non voglio passare per ",b,", vai a ",d," passando da ",w2],point]
      ];
    }else if(family==="tourism"){
      forms=v?[
        [["Vorrei vedere ",t[0]," durante il viaggio fino a ",d],point.concat("TOURIST_"+t[1])],
        [["Un percorso che tocchi ",t[0]," e ",t2[0]," prima di arrivare a ",d],point.concat("TOURIST_"+t[1],"TOURIST_"+t2[1])],
        [["Tornando qui dopo ",dur," includi ",t[0]],loop.concat("TOURIST_"+t[1])],
        [["Per la meta ",d,", preferisci ",t[0]," e non ",t2[0]],point.concat("TOURIST_"+t[1])]
      ]:[
        [["Andiamo a ",d," passando da ",t[0]],point.concat("TOURIST_"+t[1])],
        [["Nel percorso per ",d," includi ",t[0]],point.concat("TOURIST_"+t[1])],
        [["Visitiamo ",t[0]," e ",t2[0]," andando verso ",d],point.concat("TOURIST_"+t[1],"TOURIST_"+t2[1])],
        [["Facciamo un giro di ",dur," passando da ",t[0]],loop.concat("TOURIST_"+t[1])],
        [["Giro ad anello di ",dur," con ",t[0]," e ",t2[0]],loop.concat("TOURIST_"+t[1],"TOURIST_"+t2[1])],
        [["Portami a ",d,", vorrei ",t[0]," ma non ",t2[0]],point.concat("TOURIST_"+t[1])]
      ];
    }else if(family==="loop"){
      const high=["ROUND_TRIP","CURVY_HIGH","ASPHALT_ONLY"];
      forms=v?[
        [["Torna al punto di partenza dopo ",dur," seguendo strade tortuose"],high],
        [["Imposta un anello che duri al massimo ",dur," e passi per ",w],loop],
        [["Per ",dur," facciamo un percorso circolare passando per ",w," e ",w2],loop],
        [["Organizza un anello di ",dur," restando all'asciutto e fermandoci per ",action],loop.concat("AVOID_BAD_WEATHER",poi,"SERVICE_ALONG_ROUTE")],
        [["Vorrei tornare qui entro ",dur," senza autostrade, attraverso ",w],loop.concat("AVOID_HIGHWAYS")],
        [["Un giro di ",dur," con tornanti e ",t[0]],high.concat("PREFER_HAIRPINS","TOURIST_"+t[1])]
      ]:[
        [["Facciamo un giro di ",dur," passando da ",w],loop],
        [["Giro ad anello di ",dur," con tappa a ",w," e a ",w2],loop],
        [["Facciamo ",dur," di curve e ritorniamo qui passando da ",w],high],
        [["Vorrei un giro di ",dur," con tanti tornanti passando da ",w],high.concat("PREFER_HAIRPINS")],
        [["Giriamo per ",dur," evitando l'autostrada e passando da ",w],loop.concat("AVOID_HIGHWAYS")],
        [["Facciamo un giro dove non piove di ",dur," passando da ",w],loop.concat("AVOID_BAD_WEATHER")],
        [["Un anello di ",dur," con una sosta per ",action," a metà strada"],loop.concat(poi,"SERVICE_ALONG_ROUTE","MIDPOINT")],
        [["Giro di ",dur," con tornanti, ",t[0]," e ",w],high.concat("PREFER_HAIRPINS","TOURIST_"+t[1])]
      ];
    }else if(family==="preferences"){
      const high=["POINT_TO_POINT","CURVY_HIGH","ASPHALT_ONLY"],med=["POINT_TO_POINT","CURVY_MEDIUM","ASPHALT_ONLY"];
      const threshold=span("DURATION",pick(v?["35 minuti","un quarto d'ora","55 minuti"]:["15 minuti","20 minuti","mezz'ora","40 minuti","10 minuti"]));
      forms=v?[
        [["Raggiungiamo ",d," al riparo dalle precipitazioni passando per ",w],point.concat("AVOID_BAD_WEATHER")],
        [["Per arrivare a ",d," voglio strade ricche di curve, passando per ",w],high],
        [["Per ",d," va bene un itinerario turistico con sosta a ",w],med],
        [["Fino a ",d," vanno bene anche le strade bianche passando per ",w],["POINT_TO_POINT","CURVY_LOW"]],
        [["Verso ",d," usa l'autostrada soltanto se guadagni più di ",threshold],point.concat("AVOID_HIGHWAYS","HIGHWAY_THRESHOLD")],
        [["Non importa il meteo: dirigiti a ",d," via ",w],point],
        [["Arriviamo a ",d," per la via più breve anche se piove, passando da ",w],point],
        [["Raggiungi ",d," privilegiando i tornanti via ",w],high.concat("PREFER_HAIRPINS")]
      ]:[
        [["Portami a ",d," evitando le zone dove piove, passando da ",w],point.concat("AVOID_BAD_WEATHER")],
        [["Per arrivare a ",d,", cerca un itinerario al riparo dal maltempo via ",w],point.concat("AVOID_BAD_WEATHER")],
        [["Andiamo a ",d," via ",w," scegliendo le strade più tortuose"],high],
        [["Vorrei raggiungere ",d," passando da ",w," per una strada da turismo"],med],
        [["Andiamo a ",d," via ",w," anche su sterrato"],["POINT_TO_POINT","CURVY_LOW"]],
        [["Portami a ",d," passando da ",w," senza strade non asfaltate"],point],
        [["Per ",d," preferisco non usare l'autostrada salvo un risparmio di ",threshold],point.concat("AVOID_HIGHWAYS","HIGHWAY_THRESHOLD")],
        [["Portami a ",d," senza autostrada ma prendila se risparmio più di ",threshold],point.concat("AVOID_HIGHWAYS","HIGHWAY_THRESHOLD")],
        [["Raggiungiamo ",d," via ",w," senza evitare l'autostrada"],point],
        [["Non importa se piove, andiamo a ",d," via ",w],point],
        [["Andiamo a ",d," via ",w," con tante curve e tornanti"],high.concat("PREFER_HAIRPINS")],
        [["Portami a ",d," via ",w," senza autostrada"],point.concat("AVOID_HIGHWAYS")]
      ];
    }else if(family==="noaction"){
      forms=(v?[
        ["Hai mai sentito parlare di ",a,"?"],["Mi racconti la storia di ",a,"?"],["Oggi a ",a," ho visto una bella moto"],["Non impostare nessuna destinazione per ",a],["Il distributore di ",a," ieri era chiuso"],["Mi chiedo quanto piova a ",a],["Ho già prenotato un albergo a ",a],["Che ne pensi di ",a,"?"],["La moto è ferma da una settimana a ",a],["Mi ricordo le curve vicino a ",a]
      ]:[
        ["La moto è parcheggiata a ",a],["Non voglio andare a ",a],["Non serve un percorso per ",a],["Com'è la storia di ",a,"?"],["Ho già fatto benzina a ",a],["Sono stato a ",a," ieri"],["Mi piace il castello di ",a],["Mi ricordi come si cambia una gomma?"],["Quanto costa un casco a ",a,"?"],["La mia moto è già al sicuro a ",a],["Non cercare ristoranti a ",a],["Ho dormito bene a ",a],["Mi piace fare fotografie a ",a],["Oggi ho parlato di ",a],["Non voglio organizzare un giro a ",a],["Ho letto un libro su ",a],["A ",a," ho incontrato un amico"],["Ho già trovato da mangiare a ",a],["Il percorso per ",a," è stato bello"],["Non avviare la navigazione per ",a],["Oggi non devo andare da nessuna parte"],["Non serve cercare un distributore a ",a],["Sono contento di essere a ",a],["Mi piace la moto che ho visto a ",a]
      ]).map(p=>[p,["NO_ACTION"]]);
    }else throw Error(family);
    // Rotate templates independently of service/category index, to avoid coupling labels to syntax.
    const form=Math.floor(i/(family==="tourism"?15:family==="service"||family==="negation"?5:1))%forms.length;
    return make(forms[form][0],forms[form][1],split,family,form);
  }
  for(const [split,qs] of Object.entries(quotas))for(const [family,n] of Object.entries(qs)){
    let made=0;
    for(let i=0;i<n*200&&made<n;i++){const row=example(split,family,i),k=key(row.text);if(used.has(k))continue;used.add(k);row.id=`v2-${split}-${family}-${String(++made).padStart(4,"0")}`;rows.push(row)}
    if(made!==n)throw Error(`Exhausted ${split}/${family}: ${made}/${n}`);
  }
  const counts={}, roleCounts={},tagCounts={},groups=new Map(),ids=new Set(),phrases=new Set();
  for(const r of rows){
    if(ids.has(r.id)||phrases.has(key(r.text)))throw Error("duplicate "+r.id);ids.add(r.id);phrases.add(key(r.text));
    if(groups.has(r.group)&&groups.get(r.group)!==r.split)throw Error("group leakage");groups.set(r.group,r.split);
    counts[r.split]=(counts[r.split]||0)+1;roleCounts[r.split]??={};tagCounts[r.split]??={};
    if(r.tags.some(t=>!schema.tags.includes(t))||schema.exclusive_tag_groups.some(g=>g.filter(t=>r.tags.includes(t)).length>1)||schema.exclusive_tag_groups[0].filter(t=>r.tags.includes(t)).length!==1)throw Error("tags "+r.id);
    if(r.tags.includes("NO_ACTION")&&(r.tags.length!==1||r.entities.length))throw Error("no_action "+r.id);
    if(r.entities.filter(e=>e.role==="DESTINATION").length!==Number(r.tags.includes("POINT_TO_POINT")))throw Error("destination "+r.id);
    let end=0;
    for(const e of r.entities){if(e.start<end||e.end<=e.start||[...r.text].slice(e.start,e.end).join("")!==e.text||!schema.span_roles.includes(e.role))throw Error("span "+r.id);end=e.end;roleCounts[r.split][e.role]=(roleCounts[r.split][e.role]||0)+1;}
    for(const tag of r.tags)tagCounts[r.split][tag]=(tagCounts[r.split][tag]||0)+1;
  }
  if(counts.train!==2400||counts.validation!==595||counts.regression!==5)throw Error(JSON.stringify(counts));
  return {rows,counts,roleCounts,tagCounts};
}
const seedRows=fs.readFileSync(path.join(__dirname,"seed.jsonl"),"utf8").trim().split("\n").map(JSON.parse);
const schema=JSON.parse(fs.readFileSync(path.join(__dirname,"schema.json"),"utf8"));
const result=buildV2(seedRows,schema);
const dest=process.argv[2];if(!dest)throw Error("Usage: node generate_dataset_v2.cjs OUTPUT.jsonl");
fs.writeFileSync(dest,result.rows.map(r=>JSON.stringify(r)).join("\n")+"\n");
console.log(JSON.stringify({counts:result.counts,roles:result.roleCounts,tags:result.tagCounts},null,2));
