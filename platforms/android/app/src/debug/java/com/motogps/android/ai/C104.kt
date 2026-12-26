package com.motogps.android.ai

import com.motogps.android.ai.C7AndroidBridge.Proposal
import com.motogps.android.routing.RoutePreferences
import com.motogps.android.routing.RouteStyle
import org.json.JSONArray
import org.json.JSONObject

/** All variants are preliminary. No object here can change memory or launch navigation. */
internal sealed interface Review104 {
    data class Refuse(val reason:String): Review104
    data class Defaults(val change:C7ProfileChange): Review104
    data class Zone(val search:C7TouristSearch): Review104
    data class Edit(val command:ContextualRouteCommand): Review104
    data class Trip(val intent:AiRouteIntent,val explicit:Set<String>,val style:RouteStyle?,
                    val stop:C7AndroidBridge.StopSpec?,val source:String,
                    val effective:RoutePreferences?=null): Review104 {
        fun preferences(stored:RoutePreferences):PreferenceResolution {
            val seed=style?.let{C7ProfileChange(style=it).applyTo(stored)} ?: stored
            val result=C7ProfilePolicy.forRoute(seed,intent,explicit)
            if (style!=null && result.style!=style) return PreferenceResolution.Conflict("incompatible_trip_profile")
            if (result.style==RouteStyle.SHORTEST && result.avoidTolls) return PreferenceResolution.Conflict("shortest_ignores_tolls")
            return PreferenceResolution.Compatible(result)
        }
    }
}

internal sealed interface PreferenceResolution {
    data class Compatible(val value:RoutePreferences):PreferenceResolution
    data class Conflict(val reason:String):PreferenceResolution
}

internal object C104 {
    private fun no(s:String)=Review104.Refuse(s)
    private fun norm(x:String)=NluText.normalize(x).text.trim()
    private fun word(p:String)=Regex("""\b(?:$p)\b""")
    private val street=word("via|viale|piazza|piazzale|corso|largo|vicolo|borgata|frazione")
    private val civic=Regex(""" (?:al )?(?:numero civico|civico|numero) (?=[1-9]\d{0,3}(?: |$))""")
    private val emptyNumber=word("""(?:civico|numero)(?! [1-9]\d{0,3}(?: |$))""")
    private fun key(place:String):String {
        val n=norm(place)
        return if(street.containsMatchIn(n)) n.replace(civic," ") else n
    }
    private val operation=word("""(?:cambi[oa]|modific[ao]|annull[ao]|ricalcol[ao]|fine|inizio|cancellazione|aggiunta|rimozione) (?:di |della |dell |del )?(?:rotta|itinerario|destinazione|percorso|navigazione|tappa)|profilo|(?:su|lungo) (?:una |un |la |il )?(?:strada|percorso)|(?:una |un |la |il )?(?:strada|percorso|posto|zona|localit[aà]) (?:con|che|dove|senza|per)|^dove|^su |^lungo |^qualche |passando|fermandoci|visitando|mostrando|evitando|cercando|poi|oppure|per vedere|per visitare|con tornanti|cambio profilo""")
    private val generic=Regex("""(?:(?:in|su|lungo|verso) )?(?:(?:un|una|la|il|qualche) )?(?:strada|percorso|rotta|itinerario|destinazione|tappa|posto|localit[aà]|zona|strade|posti)(?: panoramic[oaie]| qualsiasi)?""")
    private fun invalidSlot(x:String):Boolean {
        val n=norm(x)
        return n.isBlank() || generic.matches(n) || operation.containsMatchIn(n) ||
            emptyNumber.containsMatchIn(n) || Regex(""" (?:da|a|ad|per|e|di|con|su|senza)$""").containsMatchIn(n)
    }

    private const val style="(touring(?: moto)?|rapido|breve|panoramico|strade secondarie)"
    private const val set="(?:usa|scegli|imposta|seleziona|applica) (?:il )?profilo "
    private const val goal="(?:andare (?:ad?|in)|raggiungere|arrivare (?:ad?|in)) "
    private val head=Regex("""^$set$style per $goal(.+)$""")
    private val reverse=Regex("""^per $goal(.+?) $set$style$""")
    private val suffix=Regex("""^(.+?) (?:con il|col|con) profilo $style( .+)?$""")
    private val profile=word("profilo")
    private val change=Regex("""^(?:da ora |da oggi )?(?:passa al|passa a|scegli il|scegli|usa il|imposta il|seleziona il) profilo $style$""")
    private fun asStyle(s:String)=requireNotNull(C7ProfilePolicy.parse("imposta profilo $s")?.style)
    private val scenic=Regex(""" (?:passando (?:da|per)|per (?:vedere|visitare)|visitando) (.+)$""")
    private val scenicKind=Regex("""(?:(?:un|una|dei|degli|delle|il|i|la|le|qualche) )?(?:(?:punt[oi]|post[oi]) panoramic[oi]|belvedere)""")
    private fun sight(value:String):String? {
        if(scenicKind.matches(value)) return "belvedere"
        if(value=="terme naturali") return "terme_naturali"
        val p=value.removePrefix("qualche ")
        return when(val cat=C7TouristSearch.parse("cerca $p in zona")?.category){
            "spiagge"->"spiaggia"
            "terme","consigliati","panorami"->null
            else->cat
        }
    }
    private val pins=word("tornant[oi]")
    private val curve=word("curv[ae]|strade dritte|strade guidate")
    private val pinTail=Regex(""" (?:e )?(?:(?:per|su|scegliendo) strade (?:ricche di |piene di |con )?|con |cercando (?:i )?|passando per (?:i )?)(?:(?:molti|tanti|numerosi) )?tornanti(?=$| (?:e )?(?:con |senza |evitando |evita |solo |per visitare |per vedere |(?:tante|molte|poche|meno|belle|qualche) curv[ae]$))""")
    private val stopMarker=word("fermandoci|fermiamoci|sosta|soste|pausa|deviazione")
    private val secondCommand=word("""(?:e(?: poi)?|poi|quindi) (?:portami|portaci|guidami|andiamo|vai|naviga|cerca|trova|mostrami|fammi vedere|annulla|cancella|avvia|imposta|aggiungi|salta|sposta)\b""")
    private val ambiguousTarget=Regex("""(?:stop|aiuto|annulla|cancella|ferma)""")
    private val scenicHead=Regex("""^(?:(?:facciamo|fammi|crea|organizza|proponimi) (?:un |il )?(?:percorso|itinerario)|(?:andiamo|passiamo)) (?:per|tra) (.+?) fino ad? (.+)$""")
    private val transitFirst=Regex("""^(?:attraversiamo|passiamo (?:da|per)|facciamo (?:tappa|visita) (?:a|ad|in)) (.+?) (?:e poi|poi|quindi) (?:andiamo|arriviamo) (?:fino )?(?:all indirizzo|a l indirizzo|a|ad|in) (.+)$""")
    private val explicitRoute=Regex("""^(?:facciamo rotta|mettiamo la rotta|fai rotta) (?:su|verso) ([\p{L} ]+)$""")
    private val civicRoute=Regex("""^(?:portami (?:in|a)|guidami (?:in|a)|vai (?:in|a)|raggiungi|andiamo (?:in|a)) ((?:via|viale|piazza|piazzale|corso|largo|vicolo|strada|borgata|frazione) [\p{L} ]+? ([1-9]\d{0,3}(?:[a-z]|/[1-9]\d{0,3})) (?:a|ad|in) [\p{L} ]+)$""")
    private val leading=Regex("""^fino ad? """)
    private val via=Regex(""" passando (?:da|per) """)
    private val split=Regex(""" (?:e poi|poi|e) (?:(?:per|da) )?""")
    private val beforeVia=Regex(""" (senza (?:le |l )?autostrad[ae]|solo (?:su )?asfalto) (passando (?:per|da) .+)$""")
    private val placeRoles=setOf("DESTINATION","WAYPOINT")
    private fun folded(x:AiRouteIntent)=x.copy(destination=x.destination?.let(::key),waypoints=x.waypoints.map(::key))

    // Caller supplies a read-only snapshot of already available preferences.
    fun decide(q:String,edit:Boolean,neural:AiRouteIntent?,spans:List<String>,stored:RoutePreferences,parse:(String)->Proposal):Review104 {
        val candidate=review(q,edit,neural,spans,parse)
        if(candidate is Review104.Trip) {
            val result=candidate.preferences(stored)
            if(result is PreferenceResolution.Conflict) return no(result.reason)
            return candidate.copy(effective=(result as PreferenceResolution.Compatible).value)
        }
        return candidate
    }
    private fun review(q:String,edit:Boolean,neural:AiRouteIntent?,spans:List<String>,parse:(String)->Proposal):Review104 {
        if(q.length !in 1..500) return no("length")
        // A comma can separate roles. Keep the original text for the old
        // parser when no structured clause is changed. Do not join commands.
        if(Regex("""[!?.](?=\s*\S)|\d\s*[,;]\s*\d""").containsMatchIn(q)) return no("multiple_clauses")
        val originalNorm=norm(q)
        // A single itinerary expressed in traversal order: require both parser and neural
        // roles to agree with the entire clause. Keep the general multi-command veto.
        if(!edit && ';' !in q) transitFirst.matchEntire(originalNorm)?.let { m ->
            val names=m.groupValues[1].split(Regex(""" (?:e poi|poi|e) """))
            val dest=m.groupValues[2].removePrefix("l indirizzo ")
            if(names.size in 1..3 && names.all { it.matches(Regex("""[\p{L} ]+""")) && !invalidSlot(it) && sight(it)==null } &&
                !invalidSlot(dest) && !C102.invalid(q) && neural!=null && !neural.noAction &&
                neural.destination?.let(::key)==key(dest) && neural.waypoints.map(::key)==names.map(::key) &&
                spans==names.map{"WAYPOINT:"+norm(it)}+listOf("DESTINATION:"+norm(dest))) {
                val core="portami a $dest passando da "+names.joinToString(" e poi ")
                val verified=parse(core) as? Proposal.Route
                if(verified!=null && verified.intent.destination?.let(::key)==key(dest) &&
                    verified.intent.waypoints.map(::key)==names.map(::key) &&
                    verified.intent.poiCategory==null && verified.explicitPreferences.isEmpty() &&
                    !neural.avoidHighways && !neural.avoidBadWeather && !neural.preferHairpins &&
                    neural.curvyLevel==CurvyLevel.LOW && neural.poiCategory==null &&
                    neural.touristCategories.isEmpty() && !neural.serviceAlongRoute)
                    return Review104.Trip(verified.intent.copy(transcript=q,rawSttTranscript=q),
                        emptySet(),null,null,"verified_transit")
            }
        }
        val pieces=q.lowercase(java.util.Locale.ROOT).split(',', ';')
        if(pieces.size>1) {
            val command=word("portami|guidami|andiamo|naviga|vai|cerca|trova|annulla|cancella|aggiungi|imposta|avvia|ferma|modifica|cambia|elimina|salta|mostrami")
            if(pieces.count { command.containsMatchIn(it) }>1 ||
                pieces.drop(1).any { command.containsMatchIn(it) } ||
                pieces.any { it.isBlank() } ||
                (';' in q && (edit || profile.containsMatchIn(norm(q)) || stopMarker.containsMatchIn(norm(q)))))
                return no("multiple_clauses")
        }
        if(edit) return try { Review104.Edit(C7Runtime.edit(q)) }
            catch(e:IllegalArgumentException) { no("editor_invalid") }
        var s=norm(q)
        secondCommand.find(s)?.let { boundary ->
            // A second imperative after an independent instruction is ambiguous.
            // Descriptive context alone is not a second instruction.
            val preceding=s.substring(0,boundary.range.first)
            if(word("portami|portaci|guidami|andiamo|vai|naviga|cerca|trova|mostrami|fammi|facciamo|annulla|cancella|avvia|imposta|aggiungi|salta|sposta|attraversiamo|passiamo").containsMatchIn(preceding))
                return no("multiple_commands")
        }
        // Civics with a suffix or sub-number must retain the literal value.
        // Accept only a complete address and concordant neural role + C7 address shape.
        if(C102.invalid(q)) {
            val literal=q.trim().lowercase(java.util.Locale.ROOT).replace(Regex("""[.!?]$"""),"")
            val m=civicRoute.matchEntire(literal) ?: return no("unsafe_or_incomplete")
            val dest=m.groupValues[1]
            val civic=m.groupValues[2]
            val plain=literal.replaceRange(m.groups[2]!!.range,civic.takeWhile(Char::isDigit))
            if(C102.invalid(plain) || neural==null || neural.noAction || neural.waypoints.isNotEmpty() ||
                neural.poiCategory!=null || neural.isRoundTrip || neural.touristCategories.isNotEmpty() ||
                neural.avoidHighways || neural.preferHairpins || neural.avoidBadWeather ||
                neural.curvyLevel!=CurvyLevel.LOW || neural.serviceAlongRoute || neural.poiStopLocation!=null ||
                invalidSlot(dest) ||
                neural.destination?.let(::norm)!=norm(dest) ||
                spans.map{it.substringBefore(':')+":"+norm(it.substringAfter(':'))}!=listOf("DESTINATION:"+norm(dest)))
                return no("civic_integrity")
            val route=parse(plain) as? Proposal.Route ?: return no("civic_integrity")
            val expected=dest.replaceRange(m.groups[2]!!.range.first-m.groups[1]!!.range.first..
                m.groups[2]!!.range.last-m.groups[1]!!.range.first,civic.takeWhile(Char::isDigit))
            if(route.intent.destination!=expected || route.intent.waypoints.isNotEmpty() ||
                route.explicitPreferences.isNotEmpty() || route.intent.poiCategory!=null) return no("civic_integrity")
            return Review104.Trip(route.intent.copy(destination=dest,transcript=q,rawSttTranscript=q),
                emptySet(),null,null,"verified_civic")
        }
        if(emptyNumber.containsMatchIn(s)) return no("missing_civic")
        C7ProfilePolicy.parse(q)?.let {return Review104.Defaults(it)}
        change.matchEntire(s)?.let{return Review104.Defaults(C7ProfileChange(style=asStyle(it.groupValues[1])))}
        var styleOnce:RouteStyle?=null
        if(profile.containsMatchIn(s)) {
            val h=head.matchEntire(s); val r=reverse.matchEntire(s); val f=suffix.matchEntire(s)
            when {
                h!=null->{styleOnce=asStyle(h.groupValues[1]);s="portami a "+h.groupValues[2]}
                r!=null->{styleOnce=asStyle(r.groupValues[2]);s="portami a "+r.groupValues[1]}
                f!=null->{styleOnce=asStyle(f.groupValues[2]);s=f.groupValues[1]+f.groupValues[3]}
                else->return no("unknown_profile_scope")
            }
            if(profile.containsMatchIn(s)) return no("multiple_profiles")
        }
        if(styleOnce==null) (C7TouristSearch.parse(q) ?: C101.zone(q))?.let{
            return if(it.town?.let(::invalidSlot)==true) no("zone_integrity") else Review104.Zone(it)
        }
        val hasStop=stopMarker.containsMatchIn(s)
        val hasPins=pins.containsMatchIn(s)
        val hasCurve=curve.containsMatchIn(s)
        val places=mutableListOf<String>()
        scenicHead.matchEntire(s)?.let { m ->
            val cats=m.groupValues[1].split(" e ").map(::sight)
            if(cats.any{it!=null}) {
                if(cats.any{it==null} || cats.distinct().size!=cats.size) return no("mixed_visit")
                places.addAll(cats.filterNotNull())
                s="portami a "+m.groupValues[2]
            }
        }
        explicitRoute.matchEntire(s)?.let { m ->
            val dest=m.groupValues[1]
            if(invalidSlot(dest) || neural==null || neural.noAction || neural.destination?.let(::key)!=key(dest) ||
                spans!=listOf("DESTINATION:"+norm(dest))) return no("route_role_mismatch")
            s="portami a "+dest
        }
        var ordered:List<String>?=null
        if(!hasStop) {
            if(hasPins) {
                val match=pinTail.find(s)
                if(match!=null) {
                    s=s.removeRange(match.range).replace(Regex(""" e (?=(?:tante|molte|poche|meno|belle|qualche) curv[ae]$)""")," con ").replaceFirst(Regex(""" e (?=con |senza |evitando |evita |solo )""")," ")
                    if(pins.containsMatchIn(s)) return no("duplicate_hairpins")
                }
                else if(s.endsWith(" e tornanti") && hasCurve) s=s.removeSuffix(" e tornanti")
                else if(!hasCurve) return no("unresolved_hairpins")
            }
            s=s.replace(Regex(""" (?:per|su) strade dritte$""")," con poche curve")
                .replace(Regex(""" (?:cercando le curve|(?:per|su) strade ricche di curve)$""")," con tante curve")
                .replace(leading,"portami a ").replace(beforeVia," $2 $1")
            val m=scenic.find(s)
            if(m!=null){
                val values=m.groupValues[1].split(" e ")
                val kinds=values.map{ sight(it) }
                if(kinds.any{it!=null}){
                    if(kinds.any{it==null} || kinds.distinct().size!=kinds.size) return no("mixed_visit")
                    places.addAll(kinds.filterNotNull())
                    s=s.substring(0,m.range.first)
                }
            }
            val v=via.find(s)
            if(v!=null){
                val tail=s.substring(v.range.last+1)
                val names=tail.split(split)
                if(names.any { invalidSlot(it) || sight(it)!=null }) return no("invalid_waypoint")
                if(names.size in 1..3 && names.all { it.matches(Regex("""[\p{L} ]+""")) } &&
                   !word("senza|con|evita|evitando|mostrando|cercando|visitare|vedere").containsMatchIn(tail)) {
                    ordered=names.map(::key)
                    s=s.substring(0,v.range.first)+" passando da "+names.joinToString(" e poi ")
                }
            }
        }
        if(s.isBlank() || C102.invalid(s)) return no("incomplete_core")
        val b=neural?.let(::folded)
        val roles=spans.map{ val type=it.substringBefore(':')
            if(type in placeRoles) type+":"+key(it.substringAfter(':')) else it }
        val raw=if(pieces.size>1 && s==norm(q)) q else s
        if(pieces.size>1 && raw!=q && ';' in q) return no("multiple_clauses")
        val p=parse(raw)
        val a=C10Policy.decide(raw,p,b)
        val b1=C10Span.decide(raw,p,b,roles,a)
        val c=C101.decide(raw,p,b,roles,b1,parse)
        val candidate=C102.decide(raw,p,b,roles,c,parse)
        val draft=candidate.draft ?: return no(candidate.reason)
        val trip=when(draft){
            is Proposal.Route->Review104.Trip(draft.intent,draft.explicitPreferences,styleOnce,null,candidate.reason)
            is Proposal.RouteWithStop->Review104.Trip(draft.baseIntent,draft.explicitPreferences,styleOnce,draft.pendingStop,candidate.reason)
            else->return no("context")
        }
        val i=trip.intent
        if(i.destination?.let{ambiguousTarget.matches(norm(it))}==true) return no("ambiguous_destination")
        if(!i.hasRouteTarget || i.noAction || (hasStop && trip.stop==null)) return no("lost_action")
        if(listOfNotNull(i.destination,trip.stop?.location).any(::invalidSlot) ||
            i.waypoints.any {invalidSlot(it) || sight(it)!=null}) return no("invalid_slot")
        if(ordered!=null && ordered!=i.waypoints.map(::key)) return no("order")
        if(b!=null && !b.noAction && b.hasRouteTarget && (styleOnce!=null || places.isNotEmpty() || ordered!=null || hasPins)) {
            if(i.destination!=null && b.destination!=null && key(i.destination)!=key(b.destination)) return no("destination_conflict")
            if(b.waypoints.isNotEmpty() && b.waypoints.map(::key)!=i.waypoints.map(::key)) return no("waypoint_conflict")
            if(i.isRoundTrip!=b.isRoundTrip) return no("kind_conflict")
        }
        if(trip.stop!=null && !C7Runtime.supportedStopSyntax(trip.stop)) return no("stop_integrity")
        if(styleOnce!=null && (i.poiCategory!=null || i.destination==null && !i.isRoundTrip)) return no("scope")
        if(places.isNotEmpty() && (i.poiCategory!=null || i.touristCategories.isNotEmpty() || trip.stop!=null))
            return no("visit_collision")
        if(hasPins && hasStop && !i.preferHairpins) return no("stop_and_pins")
        if(hasCurve && "curvy_level" !in trip.explicit) return no("curve_lost")
        val explicit=if(hasPins && !hasCurve) trip.explicit-"curvy_level" else trip.explicit
        val merged=i.copy(transcript=q,rawSttTranscript=q,preferHairpins=hasPins || i.preferHairpins,
            curvyLevel=if(hasPins && !hasCurve) CurvyLevel.LOW else i.curvyLevel,
            touristCategories=if(places.isNotEmpty()) places else i.touristCategories)
        val out=trip.copy(intent=merged,explicit=explicit)
        
        return out
    }

    fun export(v:Review104):JSONObject=JSONObject().apply {
        when(v){
            is Review104.Refuse->put("clarify",v.reason)
            is Review104.Edit->put("edit",v.command.toString())
            is Review104.Zone->put("zone",v.search.toString())
            is Review104.Defaults->put("profile",v.change.toString())
            is Review104.Trip->{
                val pref=v.effective ?: run { put("clarify","unresolved_preferences"); return@apply }
                put("intent",fields(v.intent).apply {
                    // fields() normalizes punctuation for legacy replay; the new contract
                    // carries the actual address, including a sub-number slash.
                    if(v.source=="verified_civic") put("dest",v.intent.destination ?: JSONObject.NULL)
                });put("reason",v.source)
                put("explicit",JSONArray(v.explicit.sorted()));put("effectiveStyle",pref.style.name)
                v.style?.let{put("tripStyle",it.name)}
                v.stop?.let{put("smart",it.toString())}
                put("routing",pref.applyTo(JSONObject()))
            }
        }
    }
}
