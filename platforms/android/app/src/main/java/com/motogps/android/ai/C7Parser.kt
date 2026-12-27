package com.motogps.android.ai

import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import com.motogps.android.ai.C7Grammar as G

/** Pure draft interpreter. No provider, state mutation or navigation start. */
internal object C7Parser {
    data class Span(val role:String,val start:Int,val end:Int,val text:String)
    data class Result(val status:String,val reason:String,val draft:Map<String,Any>?,val querySpans:List<Span> = emptyList())
    private class Rejected(message:String):RuntimeException(message)
    private val regexCache = ConcurrentHashMap<String, Regex>()
    private val marksRegex = Regex("\\p{M}+")
    private val normRegex = Regex("[\\p{P}\\s\\p{Z}]+")
    private val wsRegex = Regex("\\S+")
    private val spacesRegex = Regex(" +")
    private val andRegex = Regex(" e ")
    // Only inside an explicit stop clause. Never mask a place such as Lago di Garda.
    private val purposes = mapOf(
        "dormire" to "hotel", "pernottare" to "hotel", "passare la notte" to "hotel",
        "notte" to "hotel", "pernottamento" to "hotel", "alloggio" to "hotel",
        "lago" to "lake", "spiaggia" to "beach", "castello" to "castle",
        "cascata" to "waterfall", "vetta" to "peak", "parco" to "park",
        "riserva" to "reserve", "riserva naturale" to "reserve", "giardino" to "garden",
        "museo" to "museum", "sito archeologico" to "archaeology", "rovine" to "ruins",
        "monumento" to "monument", "attrazione" to "attraction", "terme" to "spa",
        "natura" to "nature", "cultura" to "culture", "panorama" to "panorama",
        "posto consigliato" to "recommended", "punto di interesse" to "recommended"
    )
    private val visit = """(?:visitare |vedere |andare )?(?:un |una |il |la |le |al |alla |alle |a un |a una )?"""
    private val purposePattern = "(?:" + G.STOP_VERBS + "|" + G.ARTICLE + G.SERVICE +
        "|" + visit + purposes.keys.sortedByDescending { it.length }.joinToString("|","(?:","))") { Regex.escape(it) }
    private val visitPrefix = Regex("^" + visit)
    private val articlePrefixRegex = Regex("^(?:un|una|il|la|del|della) ")
    private val gerundClauseRegex = Regex("""\b\p{L}{4,}(?:ndoci|ndosi) (?:per )?""")
    private val stopEvidence = Regex("""(?:${G.SERVICE_WORD}|\b(?:${G.STOP_VERBS})\b|^(?:a|ad|in|presso|al|alla|alle|allo|agli|ai) .+ per .+)""")
    private val nextLastRegex = Regex(" (?:e poi|poi) ")
    private val courtesyPrefixRegex = Regex("^(?:per favore|moto chat|senti) ")
    private fun cachedRegex(p:String):Regex = regexCache.getOrPut(p){Regex(p)}
    private fun need(ok:Boolean,msg:String){if(!ok)throw Rejected(msg)}
    private fun fold(x:String)=Normalizer.normalize(x.lowercase(Locale.ROOT),Normalizer.Form.NFD).replace(marksRegex,"")
    private fun full(p:String,s:String)=cachedRegex(p).matchEntire(s)
    private fun head(p:String,s:String)=cachedRegex("^(?:$p)").find(s)
    private fun search(p:String,s:String)=cachedRegex(p).find(s)
    private fun norm(x:String)=x.lowercase(Locale.ROOT).replace(normRegex," ").trim()
    private fun num(w:String)=if(full("[0-9]{1,4}",w)!=null)w.toInt() else G.NUM[w]
    private fun quantity(s:String):Pair<String,Int>? {
        if(s in setOf("mezz ora","mezza ora"))return "minutes" to 30
        if(s in setOf("un quarto d ora","un quarto di ora"))return "minutes" to 15
        // C7: full fractional-hour phrases, not phrase-specific corrections.
        full("([0-9]{1,4}|[a-z]+) or[ae] e (un quarto|tre quarti)(?: d ora| di ora)?",s)?.let {
            val n=num(it.groupValues[1])?:return null
            return "minutes" to (n*60+if(it.groupValues[2]=="un quarto")15 else 45)
        }
        val m=full("([0-9]{1,4}|[a-z]+) (km|chilometr[oi]|kilometr[oi]|minut[oi]|or[ae])(?: e (mezza|[0-9]{1,2}|[a-z]+)(?: minuti?)?)?",s)?:return null
        val n=num(m.groupValues[1])?:return null
        val u=m.groupValues[2];val e=m.groupValues[3]
        if(u=="ora"||u=="ore"){
            val extra=when(e){""->0;"mezza"->30;else->num(e)?:return null}
            if(extra !in 0..59)return null
            return "minutes" to n*60+extra
        }
        if(e.isNotEmpty())return null
        return (if(u.startsWith("minut"))"minutes" else "km") to n
    }
    private fun timing(s:String):Map<String,Any>{
        if(s.isEmpty()||full(G.SOON,s)!=null)return mapOf("timing" to "soon","value" to 0)
        if(full(G.HALF,s)!=null)return mapOf("timing" to "half","value" to 0)
        val q=full("(?:tra|fra) (.+)",s)?.let{quantity(it.groupValues[1])}?:throw Rejected("invalid_timing")
        need(q.second in 1..(if(q.first=="minutes")600 else 500),"timing_range")
        return mapOf("timing" to if(q.first=="minutes")"time" else "distance","value" to q.second)
    }
    private fun budget(s:String):Map<String,Any>{
        val vals=mutableMapOf<String,Int>()
        if(s.isNotEmpty()){
            val options=mutableListOf<List<Pair<String,Int>>>()
            quantity(s)?.let{options.add(listOf(it))}
            andRegex.findAll(s).forEach{m->
                val a=quantity(s.substring(0,m.range.first));val b=quantity(s.substring(m.range.last+1))
                if(a!=null&&b!=null&&a.first!=b.first)options.add(listOf(a,b))
            }
            need(options.size==1,"ambiguous_budget")
            vals.putAll(options.single())
            need(vals.all{(k,v)->v in 1..(if(k=="minutes")60 else 50)},"budget_range")
        }
        return mapOf("max_extra_minutes" to (vals["minutes"]?:10),"max_extra_km" to (vals["km"]?:10),"budget_explicit" to vals.keys.sorted())
    }
    private fun stopCategory(phrase:String):String =
        G.SERVICES[phrase] ?: when {
            full("mangiare(?: qualcosa| un boccone)?|pranzare|cenare",phrase)!=null -> "food"
            full("(?:fare|far|faccio) (?:benzina|rifornimento|il pieno)",phrase)!=null -> "fuel"
            full("(?:prendere|bere) (?:un |il )?(?:caffe|espresso)",phrase)!=null -> "coffee"
            else -> throw Rejected("unknown_stop_purpose")
        }
    private fun service(s:String,allowLocation:Boolean=false):Map<String,Any>{
        val bm=search("(?:^| )"+G.BUDGET+" ",s)
        val body=(if(bm==null)s else s.substring(0,bm.range.first).trim())
            .replace(Regex("""^(a meta (?:strada|percorso)|(?:tra|fra) [a-z0-9]+ (?:minuti|ore|km|chilometri)) (al |alla |alle |a un |a una )"""), "$1 per $2")
        val b=budget(if(bm==null)"" else s.substring(bm.range.last+1))
        val purpose=purposePattern
        val m=full("("+purpose+")(?: (.+))?",body)
        val cat:String;val whenText:String
        fun category(phrase:String)=purposes[phrase.replaceFirst(visitPrefix,"")] ?: stopCategory(phrase.replaceFirst(articlePrefixRegex,""))
        if(m!=null){cat=category(m.groupValues[1]);whenText=m.groupValues[2]}
        else {val x=full("(.+) per ("+purpose+")",body)?:throw Rejected("service_syntax")
            cat=category(x.groupValues[2]);whenText=x.groupValues[1]}
        if(allowLocation&&full("(?:a|ad|in|presso) @s@",whenText)!=null){
            need((b["budget_explicit"] as List<*>).isEmpty(),"location_budget_not_supported")
            return mapOf("category" to cat,"timing" to "location","value" to 0)+b
        }
        return mapOf("category" to if(cat=="bar")"coffee" else cat)+timing(whenText)+b
    }
    private fun prefs(s:String):Pair<String,Map<String,Any>>{
        var x=s; val v=linkedMapOf<String,Any>()
        while(true){
            val p=G.PREFS.firstNotNullOfOrNull{(pat,k,value)->search("(?:^| )(?:e )?(?:$pat)$",x)?.let{Triple(it,k,value)} }?:break
            need(p.second !in v,"duplicate_or_conflicting_preference")
            v[p.second]=p.third;x=x.substring(0,p.first.range.first).trim()
        }
        return x to v
    }
    private class View(val original:String){
        val starts=mutableMapOf<Int,Int>();val ends=mutableMapOf<Int,Int>();val spans=mutableListOf<Pair<Span,IntRange>>()
        val s:String
        init{
            var k=0
            s=wsRegex.findAll(original).map{m->val f=fold(m.value);need(f.isNotEmpty(),"empty_folded_word")
                starts[k]=m.range.first;k+=f.length;ends[k]=m.range.last+1;k++;f}.joinToString(" ")
        }
        fun add(role:String,a0:Int,b0:Int){
            var a=a0;var b=b0
            while(a<b&&s[a]==' ')a++
            while(b>a&&s[b-1]==' ')b--
            need(a in starts&&b in ends&&a<b,"query_boundary")
            val x=s.substring(a,b);val w=x.split(" ")
            need(w.size<=16&&x.length<=140&&x.any{it.isLetter()},"query_shape")
            need(w.first() !in setOf("a","ad","in","da","per","e","o","poi","con","verso","al","alla","allo","ai","agli","alle","un","una","uno")&&w.last() !in G.EDGE,"dangling_connector")
            need(search("""\b\d+ +\d+\b|\b(?:civico|numero)\b""",x)==null,"ambiguous_number")
            need("evitando" !in w && search(G.BAD_NAME,x)==null&&search(G.RESIDUAL,x)==null,"query_contains_residual_command")
            need(search(G.CONJ,x)==null,"ambiguous_query_conjunction")
            // The marker may be mistranscribed. At this stage the locality
            // has not been masked yet, so service() alone misses named stops.
            // Reject the whole query before geocoding. Only STT can supply
            // a replacement, and that hypothesis must pass the normal parser.
            need(gerundClauseRegex.findAll(x).none { m ->
                val tail = x.substring(m.range.last + 1)
                stopEvidence.containsMatchIn(tail) || runCatching { service(tail,true) }.isSuccess
            }, "unresolved_stop_clause")
            need(head(G.SERVICE_WORD,x)==null,"service_is_not_place")
            need(search("\\b(?:tra|fra)\\b",x)==null,"query_contains_timing")
            val ob=starts.getValue(a);val oe=ends.getValue(b)
            spans.add(Span(role,ob,oe,original.substring(ob,oe)) to (a until b))
        }
        fun mask():Pair<String,Map<String,List<String>>>{
            spans.sortBy{it.first.start}
            need(spans.zipWithNext().all{(a,b)->a.first.end<=b.first.start},"query_overlap")
            need(spans.map{fold(it.first.text)}.distinct().size==spans.size,"duplicate_place")
            val slots=mapOf("D" to spans.filter{it.first.role=="DESTINATION"}.map{it.first.text},"W" to spans.filter{it.first.role=="WAYPOINT"}.map{it.first.text},"S" to spans.filter{it.first.role=="STOP_LOCATION"}.map{it.first.text})
            need(slots.getValue("D").size<=1&&slots.getValue("W").size<=8&&slots.getValue("S").size<=1,"too_many_places")
            var x=s
            spans.asReversed().forEach{(p,r)-> val c=when(p.role){"DESTINATION"->"d";"WAYPOINT"->"w";else->"s"};x=x.replaceRange(r," @$c@ ")}
            return x.trim().replace(spacesRegex," ") to slots
        }
    }
    private fun chain(v:View,a:Int,b:Int,last:Boolean=false){
        var cur=a;val parts=mutableListOf<Pair<Int,Int>>()
        val matcher = if(last) nextLastRegex else cachedRegex(G.NEXT)
        matcher.findAll(v.s.substring(a,b)).forEach{m->parts.add(cur to a+m.range.first);cur=a+m.range.last+1}
        parts.add(cur to b);need(!last||parts.size>=2,"missing_then_destination")
        parts.forEachIndexed{i,(x,y)->v.add(if(last&&i==parts.lastIndex)"DESTINATION" else "WAYPOINT",x,y)}
    }
    private const val plainStopForbidden =
        """\b(?:a|ad|per|via|presso|in|con|e|o|poi|prima|dopo|tra|fra|meta|strada|percorso|tragitto|fare|prendere|bere|mangiare|pranzare|cenare|massimo|minuti|km|sosta|pausa|tappa)\b"""
    // Operational grammar only: a street designator, name and locality.
    // The full untouched query still passes View.add and normal geocoding.
    private val directAddress = Regex("""(?:via|viale|corso|piazza|piazzale|strada|vicolo|largo|traversa|lungomare|salita|contrada) +\p{L}+(?: +\p{L}+)*(?: +[1-9]\d{0,3})? +\p{L}+(?: +\p{L}+)*""")
    private fun extract(v:View,allowDirectAddress:Boolean){
        val s=v.s;var a=head("(?:per favore|moto chat|senti) ",s)?.range?.last?.plus(1)?:0
        var b=s.length;if(s.endsWith(" per favore"))b-=11
        b=a+prefs(s.substring(a,b)).first.length
        val bareEnd=b
        var body=s.substring(a,b)
        head(G.EDIT_ADD,body)?.let{v.add("WAYPOINT",a+it.range.last+1,b);return}
        full(G.EDIT_SUFFIX+"(.+) (?:come tappa|tra le tappe)",body)?.let{val r=it.groups[1]!!.range;v.add("WAYPOINT",a+r.first,a+r.last+1);return}
        head(G.EDIT_REPLACE,body)?.let{v.add("DESTINATION",a+it.range.last+1,b);return}
        head(G.DIRECT,body)?.let{v.add("DESTINATION",a+it.range.last+1,b);return}
        head(G.LOOP,body)?.let{m->
            val w=search(G.WAY,body)?:throw Rejected("loop_target_or_waypoints")
            need(quantity(body.substring(m.range.last+1,w.range.first))!=null,"loop_target")
            chain(v,a+w.range.last+1,b);return
        }
        head(G.LOOP_DEFAULT+"(?= |$)",body)?.let { m ->
            val w=search(G.WAY,body) ?: throw Rejected("loop_target_or_waypoints")
            need(w.range.first==m.range.last+1,"loop_target_or_waypoints")
            chain(v,a+w.range.last+1,b);return
        }
        search(G.STOP_MARK,body)?.let{stop->
            val tail=body.substring(stop.range.last+1)
            try{service(tail,true)}catch(e:Rejected){
                if(e.message=="location_budget_not_supported") throw e
                val purpose=purposePattern
                val locRange=full(purpose+" (?:a|ad|in|presso) (.+)",tail)?.groups?.get(1)?.range
                    ?: full("(?:a|ad|in|presso) (.+) per "+purpose,tail)?.groups?.get(1)?.range
                val start=a+stop.range.last+1
                if(locRange!=null) {
                    v.add("STOP_LOCATION",start+locRange.first,start+locRange.last+1)
                } else {
                    // Every item must repeat the locality preposition. Keep original offsets.
                    need(!stop.value.endsWith(" per "),"service_tail")
                    var offset=0
                    fun addStop(end:Int) {
                        val item=tail.substring(offset,end)
                        val place=full("(?:a|ad) ([a-z]+(?: [a-z]+){0,5})",item)?.groups?.get(1)
                            ?: throw Rejected("service_tail")
                        need(search(G.SERVICE_WORD,place.value)==null &&
                            search(plainStopForbidden,place.value)==null,"service_tail")
                        v.add("WAYPOINT",start+offset+place.range.first,start+end)
                    }
                    if(tail.startsWith("prima ")) offset="prima ".length
                    cachedRegex(G.PLAIN_JOIN).findAll(tail).forEach {
                        addStop(it.range.first)
                        offset=it.range.last+1
                    }
                    addStop(tail.length)
                }
            }
            b=a+stop.range.first;body=s.substring(a,b)
            // Preferences can end the route clause immediately before the stop.
            body=prefs(body).first
            b=a+body.length
        }
        if(body.startsWith("prima ")){chain(v,a+6,b,true);return}
        full("passiamo (?:da|per) (.+?) per andare (?:a|ad|in) (.+)",body)?.let { match ->
            listOf("WAYPOINT","DESTINATION").forEachIndexed { index,role ->
                val r=match.groups[index+1]!!.range
                v.add(role,a+r.first,a+r.last+1)
            }
            return
        }
        val h=head(G.HEAD,body);val start=a+(h?.range?.last?.plus(1)?:0);val w=search(G.WAY,body)
        need(h!=null||w!=null||(allowDirectAddress && directAddress.matches(body) && b==bareEnd), "explicit_route_anchor_required")
        if(w!=null){need(a+w.range.first>start,"missing_destination");v.add("DESTINATION",start,a+w.range.first);chain(v,a+w.range.last+1,b)}
        else v.add("DESTINATION",start,b)
    }
    private fun classify(input:String,slots:Map<String,List<String>>):Map<String,Any>{
        val cleaned=input.replaceFirst(courtesyPrefixRegex,"").removeSuffix(" per favore")
        val (s,p)=prefs(cleaned)
        val d=slots.getValue("D");val w=slots.getValue("W");val z=slots.getValue("S")
        val empty=slots.values.all{it.isEmpty()}
        full("dove (?:posso )?("+G.STOP_VERBS+"|far(?:e)? (?:benzina|rifornimento|il pieno)|faccio (?:benzina|rifornimento|il pieno)) "+G.NEARBY,s)?.let {
            need(p.isEmpty()&&empty,"nearby_conflict")
            return mapOf("kind" to "nearby_service","category" to stopCategory(it.groupValues[1]))
        }
        fun cat(m:MatchResult)=if(m.groupValues[1]=="posto per mangiare") "food" else G.SERVICES.getValue(m.groupValues[1])
        fun kind(k:String,vararg fields:Pair<String,Any>)=mapOf("kind" to k,*fields)
        val nearby=full(G.POI_REQUEST+" "+G.NEARBY,s)
            ?:full(G.SEARCH+" "+G.ARTICLE+"("+G.POI+")",s)
        nearby?.let{
            need(p.isEmpty()&&empty&&cat(it)!="viewpoint","nearby_conflict");return kind("nearby_service","category" to cat(it))}
        full(G.POI_REQUEST+" "+G.NEAR_ANCHOR+" @d@",s)?.let{need(p.isEmpty()&&cat(it)!="viewpoint"&&d.size==1,"named_anchor_conflict");return kind("service_near_anchor","category" to cat(it),"destination" to d.single())}
        full(G.POI_REQUEST+" (?:a|ad|in) @d@",s)?.let{need(p.isEmpty()&&cat(it)!="viewpoint"&&d.size==1,"destination_service_preferences");return kind("service_at_destination","category" to cat(it),"destination" to d.single())}
        if(full(G.EDIT_ADD+"@w@|"+G.EDIT_SUFFIX+"@w@ (?:come tappa|tra le tappe)",s)!=null){need(p.isEmpty()&&w.size==1,"edit_preferences");return kind("add_place","place" to w.single())}
        if(full("(?:"+G.EDIT_REPLACE+")@d@",s)!=null){need(p.isEmpty()&&d.size==1,"edit_preferences");return kind("replace_destination","destination" to d.single())}
        // Cardinal orientation is a tour parameter, not a place to geocode.
        val directionAfterTarget=full(G.LOOP_DEFAULT+"(?: (?:di|da) (.+?))? verso (nord|est|sud|ovest)",s)
        val directionBeforeTarget=full(G.LOOP_DEFAULT+" verso (nord|est|sud|ovest)(?: (?:di|da) (.+))?",s)
        (directionAfterTarget ?: directionBeforeTarget)?.let {
            need(empty,"loop_unexpected_place")
            val word=if(directionAfterTarget!=null) it.groupValues[2] else it.groupValues[1]
            val bearing=mapOf("nord" to 0,"est" to 90,"sud" to 180,"ovest" to 270).getValue(word)
            val quantityText=if(directionAfterTarget!=null) it.groupValues[1] else it.groupValues[2]
            val fields=kind("round_trip","waypoints" to w,"preferences" to p,"orientation" to bearing).toMutableMap()
            if(quantityText.isNotEmpty()){
                val q=quantity(quantityText)?:throw Rejected("loop_target")
                need(q.second in (if(q.first=="km")30..300 else 30..480),"loop_range")
                fields["target_unit"]=q.first;fields["target"]=q.second
            }
            return fields
        }
        full(G.LOOP+"(.+?)(?: ("+G.WAY_CHAIN+"))?",s)?.let{
            val q=quantity(it.groupValues[1])?:throw Rejected("loop_target")
            need(q.second in (if(q.first=="km")30..300 else 30..480),"loop_range")
            return kind("round_trip","target_unit" to q.first,"target" to q.second,"waypoints" to w,"preferences" to p)
        }
        full(G.LOOP_DEFAULT+"(?: "+G.WAY_CHAIN+")?",s)?.let {
            need(d.isEmpty()&&z.isEmpty(),"loop_unexpected_place")
            return kind("round_trip","waypoints" to w,"preferences" to p)
        }
        val marker=search(G.STOP_MARK,s)
        val srv=marker?.let {
            val tail=s.substring(it.range.last+1)
            if(full("(?:prima )?(?:a|ad) @w@(?: e(?: poi)? (?:a|ad) @w@)*",tail)!=null && w.isNotEmpty()) null else service(tail,true)
        }
        val (route, beforeStopPrefs)=if(marker==null) s to emptyMap<String,Any>()
            else prefs(s.substring(0,marker.range.first))
        need(beforeStopPrefs.keys.none { it in p }, "duplicate_or_conflicting_preference")
        val routePrefs=beforeStopPrefs+p
        if(full("passiamo (?:da|per) @w@ per andare (?:a|ad|in) @d@",route)!=null||full(G.ROUTE_HEAD+"@d@(?: "+G.WAY_CHAIN+")?",route)!=null||full("prima @w@(?: e poi @w@)* (?:e )?poi @d@",route)!=null){
            need(d.size==1,"destination_required")
            val out=kind("new_route","destination" to d.single(),"waypoints" to w,"preferences" to routePrefs).toMutableMap()
            if(srv!=null){
                if(srv["timing"]=="location"){need(z.size==1,"stop_location_required");out["service"]=srv+("location" to z.single())}
                else {need(z.isEmpty(),"unexpected_stop_location");out["service"]=srv}
            }else need(z.isEmpty(),"unexpected_stop_location")
            return out
        }
        need(marker==null,"route_service_without_route")
        if(empty&&p.isEmpty()){
            val m=full(G.STOP_HEAD+" "+G.STOP_OBJECT+"(.+)",s)
            val m2=if(m==null)full("(.+?) (?:vorrei|prendiamo|facciamo|fermiamoci per) ("+purposePattern+"(?: .*)?)",s) else null
            val tail=m?.groupValues?.get(1)?:m2?.let{it.groupValues[2]+" "+it.groupValues[1]}
            if(tail!=null){val v=service(tail);need(v["category"] in setOf("coffee","fuel","food","viewpoint","hotel") || v["category"] in purposes.values,"unsupported_smart_stop_category");return kind("smart_stop")+v}
        }
        throw Rejected("unrecognized_or_unconsumed_syntax")
    }
    fun parse(text:String,editable:Boolean=false,allowDirectAddress:Boolean=false):Result {
        try{
            need(text.length in 1..500&&text==norm(text)&&'@' !in text,"not_normalized")
            val v=View(text);var slots=mapOf("D" to emptyList<String>(),"W" to emptyList(),"S" to emptyList())
            val draft=try{classify(v.s,slots)}catch(e:Rejected){extract(v,allowDirectAddress && !editable);val m=v.mask();slots=m.second;classify(m.first,slots)}
            val k=draft.getValue("kind")
            need(k !in setOf("smart_stop","add_place","replace_destination")||editable,"editable_route_required")
            val count=when(k){"new_route"->1+(draft["waypoints"] as List<*>).size+if((draft["service"] as? Map<*,*>)?.get("timing")=="location")1 else 0
                "round_trip"->(draft["waypoints"] as List<*>).size;"service_at_destination","service_near_anchor","add_place","replace_destination"->1;else->0}
            need(slots.values.sumOf{it.size}==count,"unconsumed_places")
            return Result("draft","explicit_full_syntax",draft,v.spans.map{it.first})
        }catch(e:Rejected){
            if(e.message=="explicit_route_anchor_required"){
                try{
                    val v=View(text)
                    need(text.length<=100&&v.s.split(" ").size in 1..4&&text.all{it.isLetter()||it==' '}&&head("(?:via|viale|corso|piazza|piazzale|strada|vicolo|largo|traversa|lungomare|salita|contrada) ",v.s)==null,"bare_query_shape")
                    v.add("DESTINATION",0,v.s.length)
                    return Result("conditional","bare_exact_locality_required",mapOf("kind" to "new_route","destination" to text,"waypoints" to emptyList<String>(),"preferences" to emptyMap<String,Any>()),v.spans.map{it.first})
                }catch(_:Rejected){}
            }
            return Result("clarify",e.message?:"invalid_input",null)
        }catch(e:IllegalArgumentException){return Result("clarify","invalid_input",null)}
    }
}
