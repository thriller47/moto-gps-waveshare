package com.motogps.android.ai

import com.motogps.android.ai.C7AndroidBridge.Proposal

/** Offline arbitration. Output is a review candidate only.
 * No location is invented. All route slots come from the original engines.
 * Explicit stop contracts, editing, profile changes and zones stay separate. */
internal object C101 {
    private fun words(p:String)=Regex("""\b(?:$p)\b""")
    private fun norm(x:String)=NluText.normalize(x).text.trim()
    private fun veto(reason:String)=C10Policy.Decision(null,reason)
    private val unsafe=words("""non(?! piove\b)|forse|invece|oppure|anzi|o|domani|ieri|prenot\w*|annulla|cancella|rimuovi|sostituisci|aggiungi|salta|sposta|quanto|quando|se|sapere|piacerebbe|lascia perdere|a che ora|volevo sapere|stavo|potrei|arriverei""")
    private val missing=words("""(?:evita|evitando|senza|con|per|verso|da|di|a|ad|tra|fra|poi|e|passando|fermandoci|prima|dopo|ma|un|una|dei|delle|il|la|in|oppure)$""")
    private val stop=words("""fermandoci|fermiamoci|fermiamo|sost[ae]|pausa|deviazione|met[aà] strada|tra \d+|fra \d+""")
    private val highway=words("autostrad[ae]")
    private val positive=words("usando|usa|prendi|prendendo|consenti|consentendo")
    private val negative=words("senza|evita|evitando|escludi|escludendo")
    private val residue=words("""mostr\w*|visit\w*|vedere|evita\w*|cerc\w*|passando|fermandoci|per|senza|verso|lungo|dove|sulla strada|sul tragitto|durante|arrivare|raggiung\w*|infine|poi|prima|quindi|attraverso|accompagn\w*|indicazioni|tornant[oi]|con|voglio|vorrei|maltempo|pioggia|in moto|da qui""")
    private val request=words("""arriv\w*|destinazione|meta|raggiung\w*|percorso|strada per|itinerario|indicazioni|port\w*|andare|andiamo|vai|guid\w*|viaggio|navig\w*|passiamo|accompagn\w*|tapp[ae]|partiamo|direzione|rotta|tragitto|indirizzo|giro|anello|circuito""")
    private val service=words("""ristorant\w*|bar|caff[eè]|hotel|benzina|distributore|albergo|carburante|mangiare|dormire""")
    private val street=words("via|viale|piazza|piazzale|corso|largo|vicolo|borgata|frazione")
    private val weather=Regex(""" (?:e )?(?:(?:con (?:il )?|dove (?:c [eè] (?:il )?|fa |[eè] previsto |ci sia )|cercando (?:il )?)(?:bel tempo|tempo bello|sole)|(?:(?:cercando di |vorrei )?evitare|evita|evitando|senza) (?:la |il )?(?:pioggia|maltempo|vento forte)|dove non piove)(?: e senza vento forte)?$""")
    private val bends=Regex(""" (?:e )?(?:(?:per|su) strade (?:piene di |con )?|con |passando per (?:i )?)(?:(?:molti|tanti|numerosi) )?tornanti$""")
    private val avoid=Regex(""" (?:e )?(?:senza|evitando|evita|escludendo|escludi) (?:prendere )?(?:le |l )?autostrad[ae]$""")
    private val paved=Regex(""" (?:e )?(?:solo (?:su )?asfalto|(?:senza|evitando|evita|escludendo|escludi) (?:gli |lo )?sterrat[oi])$""")
    private val visit=Regex(""" (?:per (?:vedere|visitare)|visitando|mostrando(?:mi|ci)?|passando per|cercando) (.+?)(?: lungo (?:la strada|il percorso|il tragitto))?$""")
    private val unresolved=words("""autostrad[ae]|tornant[oi]|sterrat[oi]|ghiaia|asfalt\w*|curve|pedaggi|traghetti|sole|pioggia|tempo|vento|maltempo|evit\w*|senza|strade bianche|fuoristrada""")
    private val quantity=Regex("""\b(\d{1,3}|un|una|due|tre|quattro|cinque|sei|sette|otto) (ore|ora|minuti|km|chilometri)\b""")
    private val number=mapOf("un" to 1,"una" to 1,"due" to 2,"tre" to 3,"quattro" to 4,"cinque" to 5,"sei" to 6,"sette" to 7,"otto" to 8)
    private fun validLoop(x:AiRouteIntent,s:String):Boolean {
        val q=quantity.findAll(s).singleOrNull() ?: return false
        val n=q.groupValues[1].toIntOrNull() ?: number[q.groupValues[1]] ?: return false
        if (x.destination!=null || !words("anello|giro|circuito|circolare").containsMatchIn(s)) return false
        return when(q.groupValues[2]){
            "ore","ora"->n in 1..8 && x.maxDurationMin==n*60 && x.targetDistanceKm==null
            "minuti"->n in 30..480 && x.maxDurationMin==n && x.targetDistanceKm==null
            else->n in 30..300 && x.targetDistanceKm==n && x.maxDurationMin==null
        }
    }

    private fun category(raw:String):String? {
        val phrase=raw.removePrefix("delle ").removePrefix("dei ")
        if (phrase=="terme naturali") return "terme_naturali"
        return when(val id=C7TouristSearch.parse("cerca $phrase in zona")?.category){
            "spiagge"->"spiaggia"
            "terme","consigliati","panorami"->null
            else->id
        }
    }
    fun zone(text:String):C7TouristSearch? {
        val q=norm(text)
        if (unsafe.containsMatchIn(q) || missing.containsMatchIn(q) || text.length>500) return null
        return C7TouristSearch.parse(q.replaceFirst(Regex("""^(?:mostrami|mostraci|mi trovi|mi cerchi|vorrei vedere|suggeriscimi) """),"cerca "))
    }

    private fun AiRouteIntent.slots()=listOfNotNull(destination)+waypoints
    private fun AiRouteIntent.bad()=slots().any { residue.containsMatchIn(norm(it)) || it.isBlank() }
    private fun same(a:AiRouteIntent,b:AiRouteIntent)=
        a.isRoundTrip==b.isRoundTrip && a.maxDurationMin==b.maxDurationMin &&
        a.targetDistanceKm==b.targetDistanceKm && a.slots().map(::norm)==b.slots().map(::norm)

    // Account for every role and numeric token, including address numbers.
    private fun grounded(x:AiRouteIntent,spans:List<String>,s:String):Boolean {
        if (x.noAction || x.bad() || x.poiCategory!=null || x.poiStopLocation!=null ||
            x.serviceAlongRoute || x.nearbyNamedAnchor || !x.asphaltOnly || x.waypoints.size>3) return false
        if (x.isRoundTrip) {
            if (!validLoop(x,s)) return false
        } else if (x.destination==null || x.maxDurationMin!=null || x.targetDistanceKm!=null) return false
        fun byRole(role:String)=spans.filter { it.startsWith("$role:") }.map { norm(it.substringAfter(':')) }
        if (byRole("DESTINATION")!=listOfNotNull(x.destination).map(::norm) ||
            byRole("WAYPOINT")!=x.waypoints.map(::norm) ||
            spans.any { it.substringBefore(':') !in setOf("DESTINATION","WAYPOINT","DURATION") }) return false
        var left=" $s "
        if (x.isRoundTrip) left=left.replace(quantity," ")
        val slots=x.slots().map(::norm)
        if (slots.distinct().size!=slots.size) return false
        for (p in slots.sortedByDescending { it.length }) {
            if (" $p " !in left || (p.any(Char::isDigit) && !street.containsMatchIn(p))) return false
            left=left.replaceFirst(" $p "," @ ")
        }
        if (left.any(Char::isDigit) || street.containsMatchIn(left) || unresolved.containsMatchIn(left) ||
            service.containsMatchIn(left) || !request.containsMatchIn(left)) return false
        if (x.waypoints.isEmpty() && words("passando|prima|poi|tappa|infine").containsMatchIn(left)) return false
        return !Regex("""\b(?:a|ad|da|verso|fino a) (?!@|qui |me |raggiungere |destinazione |casa |\d+ |un |una )""").containsMatchIn(left)
    }

    fun decide(q:String, base:Proposal, b:AiRouteIntent?, spans:List<String>, old:C10Policy.Decision,
               parse:(String)->Proposal):C10Policy.Decision {
        var s=norm(q)
        if (q.length !in 1..500 || unsafe.containsMatchIn(s) || missing.containsMatchIn(s) ||
            (highway.containsMatchIn(s) && positive.containsMatchIn(s) && negative.containsMatchIn(s)))
            return veto("unsafe")
        if (base is Proposal.RouteWithStop || stop.containsMatchIn(s) || base is Proposal.BareLocality) return old
        if (base !is Proposal.Route && base !is Proposal.Clarify) return veto("context")
        if (base is Proposal.Route && base.intent.poiCategory!=null) return old
        if (service.containsMatchIn(s)) return old
        if (Regex("""\d\s*[-,./]\s*[\d\p{L}]|\d\p{L}""").containsMatchIn(q)) return veto("numeric_integrity")
        val features=mutableSetOf<String>()
        val categories=mutableListOf<String>()
        while(true) {
            val m=listOf(weather to "avoid_bad_weather",bends to "hairpins",avoid to "avoid_highways",
                paved to "asphalt_only",visit to "tourism").firstNotNullOfOrNull { (rx,k)->rx.find(s)?.let{it to k} } ?: break
            val (part,k)=m
            if (!features.add(k)) return veto("duplicate")
            if (k=="tourism") {
                val id=category(part.groupValues[1]) ?: return veto("unknown_tourist_tail")
                categories.add(id)
            }
            s=s.substring(0,part.range.first)
        }
        if (features.isEmpty() && old.draft!=null && old.reason!="bert_review" &&
            old.reason!="span_review" && (base as? Proposal.Route)?.intent?.bad()!=true) return old
        if (s.isBlank() || missing.containsMatchIn(s) || quantity.findAll(s).count()>1) return veto("incomplete")
        val stripped=if(features.isEmpty()) base else parse(s)
        val c=(stripped as? Proposal.Route)?.intent?.takeIf{!it.bad() && it.poiCategory==null}
        if (stripped is Proposal.Clarify && stripped.reason !in setOf("explicit_route_anchor_required",
            "loop_target_or_waypoints","query_contains_residual_command","loop_target","unrecognized_or_unconsumed_syntax","not_normalized"))
            return veto("protected_rejection")
        val neural=b?.takeIf{grounded(it,spans,s)}
        if (c!=null && b!=null && !b.noAction && b.hasRouteTarget && !b.bad() && !same(c,b))
            return veto("target_conflict")
        if (neural!=null && c!=null && !same(c,neural)) return veto("slots")
        if (features.isEmpty()) {
            if (old.draft!=null && (old.draft as? Proposal.Route)?.intent?.bad()!=true) return old
            if (neural==null || neural.avoidBadWeather || neural.preferHairpins || neural.touristCategories.isNotEmpty() ||
                neural.avoidHighways || neural.curvyLevel!=CurvyLevel.LOW || stripped !is Proposal.Clarify) return veto("unverified")
            return C10Policy.Decision(Proposal.Route(neural),"neural_slots")
        }
        if (unresolved.containsMatchIn(s)) {
            if (old.draft===base && base is Proposal.Route && !base.intent.bad() && categories.isEmpty() &&
                "hairpins" !in features) return old
            return veto("residual")
        }
        val core=neural ?: c ?: return veto("unresolved_core")
        if (core.isRoundTrip && !validLoop(core,s)) return veto("loop_check")
        if (core.waypoints.isNotEmpty() && c==null) return veto("waypoint_check")
        val pins="hairpins" in features
        val explicit=features.filterNot{it=="tourism" || it=="hairpins"}.toMutableSet()
        if (pins) explicit.add("curvy_level")
        val intent=core.copy(transcript=q,rawSttTranscript=q,avoidBadWeather="avoid_bad_weather" in features,
            preferHairpins=pins,curvyLevel=if(pins) CurvyLevel.HIGH else CurvyLevel.LOW,
            touristCategories=categories.toList(),avoidHighways="avoid_highways" in features,asphaltOnly=true)
        return C10Policy.Decision(Proposal.Route(intent,explicit),if(neural!=null)"neural_composed" else "grammar_composed")
    }
}
