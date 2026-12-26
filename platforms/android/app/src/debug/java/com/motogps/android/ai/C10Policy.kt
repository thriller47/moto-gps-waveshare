package com.motogps.android.ai

import com.motogps.android.ai.C7AndroidBridge.Proposal

/** Offline experiment only. No geocoder, side effects or authority to navigate.
 * Editor, profile and zone are separately owned by C7, before route arbitration. */
internal object C10Policy {
    data class Decision(val draft: Proposal?, val reason: String)
    private fun block(reason: String) = Decision(null,reason)
    private fun norm(x:String) = NluText.normalize(x).text.trim()
    private fun words(pattern:String) = Regex("""\b(?:$pattern)\b""")
    private val unsafe = words("""oppure|o|anzi|forse|invece|prenota\w*|ieri|domani|non(?! piove\b)|quanto|quanto tempo|se potessi|annulla|cancella|rimuovi|sostituisci|aggiungi|salta|sposta""")
    private val incomplete = words("""(?:evitando|senza|passando|fermandoci|per|e|da|tra|fino a|con|verso)$""")
    private val stop = words("""fermandoci|fermiamoci|fermiamo|sosta|soste|pausa|deviazione|metà strada|meta strada|a metà|a meta|tra \d+|fra \d+""")
    private val residue = words("""per visitare|per vedere|visitando|mostrando|mostrami|cercando|lungo (?:la|il)|lungo strada|sulla strada|sul tragitto|durante il|sul percorso|fino a|raggiungiamo|passando|fermandoci|fermiamo|quindi|infine|dove|senza|evita|evitando|preferisco|vorrei|maltempo|con|fissa la|^(?:vado|andiamo|portami|zona|punto chiamato)""")
    private val request = Regex("""^(?:(?:per favore|senti) )?(?:(?:mi |ci )?(?:andiamo|vai|portami|portaci|guidami|accompagnami|naviga|raggiungiamo|arriviamo|dammi|trovami|mostrami|fai|fammi|crea|organizza|proponimi|facciamo|mi porti|mi guidi|accompagni|puoi guidarmi|puoi portarmi|vorrei|voglio|giro|un giro|percorso|destinazione|direzione|indicazioni|mi dai))\b""")
    private val weather = words("""bel tempo|tempo bello|sole|pioggia|piove|maltempo|vento forte|non ci bagniamo""")
    private val pins = words("tornant[oi]")
    private val highway = words("autostrad[ae]")
    private val curves = words("curve|curv[ao]|guidate")
    private val tour = mapOf("castell[oi]" to "castello","muse[oi]" to "museo","lago|laghi" to "lago",
        "spiaggi[ae]" to "spiaggia","belvedere" to "belvedere","vett[ea]" to "vetta",
        "cascat[ae]" to "cascata","terme naturali" to "terme_naturali","rovine" to "rovine",
        "sit[oi] archeologic[oi]" to "archeologia","monument[oi]" to "monumento",
        "parco|parchi" to "parco","giardin[oi]" to "giardino","riserv[ae]" to "riserva",
        "attrazion[ei]" to "attrazione").mapKeys { words(it.key) }
    private fun badPlace(s:String) = s.isBlank() || residue.containsMatchIn(norm(s)) || stop.containsMatchIn(norm(s))
    private fun AiRouteIntent.places() = listOfNotNull(destination)+waypoints
    private fun conflict(a: AiRouteIntent,b: AiRouteIntent): Boolean {
        if (b.noAction) return false
        if (a.destination!=null && b.destination!=null && norm(a.destination)!=norm(b.destination)) return true
        if (b.waypoints.isNotEmpty() && a.waypoints.map(::norm)!=b.waypoints.map(::norm)) return true
        if (b.isRoundTrip!=a.isRoundTrip && b.hasRouteTarget) return true
        if (b.maxDurationMin!=null && a.maxDurationMin!=b.maxDurationMin) return true
        if (b.targetDistanceKm!=null && a.targetDistanceKm!=b.targetDistanceKm) return true
        return a.poiCategory!=null && b.poiCategory!=null && a.poiCategory!=b.poiCategory
    }

    fun decide(text:String, base:Proposal, bert:AiRouteIntent?): Decision {
        val s=norm(text)
        if (text.length !in 1..500 || unsafe.containsMatchIn(s) || incomplete.containsMatchIn(s))
            return block("unsafe_or_incomplete")
        if (base is Proposal.BareLocality) return block("requires_exact_locality")
        if (base is Proposal.RouteWithStop) {
            if (!C7Runtime.supportedStopSyntax(base.pendingStop) || base.baseIntent.places().any(::badPlace))
                return block("stop_integrity")
            if (bert!=null && conflict(base.baseIntent,bert)) return block("stop_conflict")
            return Decision(base,"c7_stop")
        }
        if (stop.containsMatchIn(s)) return block("unresolved_stop")
        if (base !is Proposal.Route && base !is Proposal.Clarify) return block("wrong_context")
        val c=(base as? Proposal.Route)?.intent
        // Discard a syntactically contaminated slot before comparing viable targets.
        val valid=c?.takeUnless { it.places().any(::badPlace) }
        if (valid!=null && bert!=null && conflict(valid,bert)) return block("target_conflict")
        if (valid!=null && valid.poiCategory!=null) return Decision(base,"c7_service")
        val requestedTour=if (words("visitare|visitando|vedere|mostrando|cercando|passando per|lungo").containsMatchIn(s))
            tour.filterKeys { it.containsMatchIn(s) }.values.toSet() else emptySet()
        val meteo=weather.containsMatchIn(s)
        val hairpins=pins.containsMatchIn(s)
        if (valid!=null && (!meteo || valid.avoidBadWeather) && (!hairpins || valid.preferHairpins) &&
            requestedTour.isEmpty()) return Decision(base,"c7_route")
        if (base is Proposal.Clarify && base.reason !in setOf("explicit_route_anchor_required",
            "loop_target_or_waypoints","query_contains_residual_command","loop_target",
            "unrecognized_or_unconsumed_syntax","not_normalized")) return block("protected_rejection")
        val b=bert ?: return block("missing_neural")
        if (!request.containsMatchIn(s) || b.noAction || !b.hasRouteTarget || b.poiCategory!=null ||
            b.serviceAlongRoute || b.poiStopLocation!=null || b.nearbyNamedAnchor ||
            b.places().any { badPlace(it) || " "+norm(it)+" " !in " $s " }) return block("unsupported_neural")
        if (b.isRoundTrip) {
            if (b.destination!=null || (b.maxDurationMin==null)==(b.targetDistanceKm==null) ||
                b.maxDurationMin?.let { it !in 30..480 }==true ||
                b.targetDistanceKm?.let { it !in 30..300 }==true ||
                !words("giro|anello|circuito").containsMatchIn(s)) return block("loop_bounds")
        } else if (b.destination==null || b.maxDurationMin!=null || b.targetDistanceKm!=null)
            return block("missing_destination")
        if (c!=null && valid==null) {
            val d=b.destination?.let(::norm) ?: return block("missing_prefix")
            if (c.destination?.let(::norm)?.startsWith("$d ")!=true ||
                c.waypoints.map(::norm)!=b.waypoints.map(::norm) || requestedTour.isEmpty())
                return block("unverified_tail")
        }
        if (b.waypoints.isNotEmpty() || words("via|viale|piazza|corso|civico|prima|poi|tappa|tappe").containsMatchIn(s) ||
            (!b.isRoundTrip && s.any(Char::isDigit)) || (words("passando").containsMatchIn(s) && requestedTour.isEmpty()))
            return block("protected_slots")
        if (b.touristCategories.toSet()!=requestedTour || b.avoidBadWeather!=meteo ||
            b.preferHairpins!=hairpins || b.avoidHighways!=highway.containsMatchIn(s) ||
            !b.asphaltOnly || words("sterrat[oi]|ghiaia|asfalto|pedaggi|traghetti").containsMatchIn(s) ||
            (highway.containsMatchIn(s) && !words("evita|evitando|senza").containsMatchIn(s)) ||
            (b.curvyLevel!=CurvyLevel.LOW && !curves.containsMatchIn(s) && !hairpins) ||
            (curves.containsMatchIn(s) && b.curvyLevel==CurvyLevel.LOW))
            return block("preference_conflict")
        if (valid!=null && (valid.places().map(::norm)!=b.places().map(::norm) ||
            valid.isRoundTrip!=b.isRoundTrip || valid.maxDurationMin!=b.maxDurationMin ||
            valid.targetDistanceKm!=b.targetDistanceKm || valid.avoidHighways!=b.avoidHighways))
            return block("route_conflict")
        val explicit=mutableSetOf<String>()
        if (b.avoidHighways) explicit.add("avoid_highways")
        if (b.curvyLevel!=CurvyLevel.LOW) explicit.add("curvy_level")
        if (meteo) explicit.add("avoid_bad_weather")
        return Decision(Proposal.Route(b,explicit),"bert_review")
    }
}
