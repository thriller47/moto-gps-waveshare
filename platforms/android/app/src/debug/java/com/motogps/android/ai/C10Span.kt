package com.motogps.android.ai

import com.motogps.android.ai.C7AndroidBridge.Proposal

/** Alternative review-only path after a grammar miss. Never replace a C7 draft. */
internal object C10Span {
    private val street = Regex("""\b(via|viale|piazza|corso|vicolo|largo|strada|piazzale)\b""")
    private val route = Regex("""\b(arrivare|arrivo|destinazione|raggiunger\w*|portami|andare|andiamo|vai|guidami|percorso|accompagn\w*|indicazioni|strada per|viaggio|naviga|itinerario|partiamo|direzione|rotta|tappa|tragitto|indirizzo)\b""")
    private val query = Regex("""\b(cerc\w+|trov\w+|mi serve|ho bisogno|vorrei|mostr\w+)\b""")
    private val forbid = Regex("""\b(no|non|mai|forse|vorresti|sarebbe|penso|come|quanto|dovrei|potrei|sapere|costo|prenot\w*|ieri|domani|stavo|ero|dicevo|dopo aver|evita\w*|senza|meteo|tempo|curve|tornanti|autostrad\w*|sterrat\w*|ghiaia|asfalt\w*|pavimentat\w*|strade bianche|fuoristrada|sentieri|vicino a|nei pressi di|mostrando|visitare|lungo|invece|oppure|anzi|tra|fra|minuti|ore|km|chilometri|ferma\w*)\b""")
    private val poi = mapOf("fuel" to "benzina|distributore|carburante","hotel" to "hotel|albergo",
        "restaurant" to "ristorante|trattoria","cafe" to "caff[eè]|caffetteria","bar" to "bar")
    private fun norm(x:String)=NluText.normalize(x).text.trim()
    fun decide(q:String, base:Proposal, b:AiRouteIntent?, spans:List<String>, first:C10Policy.Decision):C10Policy.Decision {
        if (first.reason !in setOf("unsupported_neural","protected_slots") ||
            base !is Proposal.Clarify || b==null || b.noAction || !b.hasRouteTarget ||
            b.serviceAlongRoute || b.poiStopLocation!=null || b.nearbyNamedAnchor ||
            b.isRoundTrip || b.maxDurationMin!=null || b.targetDistanceKm!=null ||
            b.curvyLevel!=CurvyLevel.LOW || b.preferHairpins || b.avoidBadWeather ||
            b.avoidHighways || !b.asphaltOnly || b.touristCategories.isNotEmpty()) return first
        val s=norm(q)
        if (forbid.containsMatchIn(s) || s.length>180 || Regex("""\d\s*[./,–-]\s*[\d\p{L}]|\d\p{L}""").containsMatchIn(q)) return first
        if (b.poiCategory!=null) {
            val kinds=poi.filterValues { Regex("""\b(?:$it)\b""").containsMatchIn(s) }.keys
            if (kinds!=setOf(b.poiCategory) || spans.isNotEmpty() || b.destination!=null ||
                b.waypoints.isNotEmpty() || !query.containsMatchIn(s) ||
                !Regex("""\b(qui|attorno|vicinanze|zona|vicin[oi]|dintorni|intorno a me)\b""").containsMatchIn(s) ||
                Regex("""\b(?:a|ad|in|di|per) (?!me\b|zona\b)""").containsMatchIn(s)) return first
        } else {
            if (b.destination==null || !route.containsMatchIn(s) || b.waypoints.size>3) return first
            val wanted=listOf("DESTINATION:"+norm(b.destination))+b.waypoints.map{"WAYPOINT:"+norm(it)}
            if (spans.map{it.substringBefore(':')+":"+norm(it.substringAfter(':'))}.sorted()!=wanted.sorted()) return first
            if (spans.filter{it.startsWith("WAYPOINT:")}.map{norm(it.substringAfter(':'))}!=b.waypoints.map(::norm)) return first
            val slots=(listOf(b.destination)+b.waypoints).map(::norm)
            if (slots.distinct().size!=slots.size) return first
            var remainder=" $s "
            for (p in slots.sortedByDescending{it.length}) {
                if (p.isBlank() || " $p " !in remainder || p.any(Char::isDigit) && !street.containsMatchIn(p) ||
                    Regex("""\b(oppure|passando|quindi|infine|poi|prima|dove|per|verso|lungo|fermandoci|indicazioni)\b""").containsMatchIn(p)) return first
                remainder=remainder.replaceFirst(" $p "," @ ")
            }
            if (remainder.any(Char::isDigit) || street.containsMatchIn(remainder.replace("strada per","")) ||
                Regex("""\b(?:a|da|ad|verso|per) (?!@|arrivare|raggiungere|andare|favore)""").containsMatchIn(remainder) ||
                (slots.size==1 && Regex("""\b(passando|tappa|prima|poi|via)\b""").containsMatchIn(remainder))) return first
        }
        return C10Policy.Decision(Proposal.Route(b),"span_review")
    }
}
