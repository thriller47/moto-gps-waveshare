package com.motogps.android.ai

import java.util.Locale

/** Conservative Kotlin policy: no invented place, no silent conflicting anchors. */
internal data class NluMapped(val intent: AiRouteIntent, val review: List<String>, val raw: NluPrediction? = null)
internal object NluIntentMapper {
    private val numbers=mapOf("un" to 1,"uno" to 1,"una" to 1,"due" to 2,"tre" to 3,"quattro" to 4,
        "cinque" to 5,"sei" to 6,"sette" to 7,"otto" to 8,"nove" to 9,"dieci" to 10,
        "quindici" to 15,"venti" to 20,"trenta" to 30,"quaranta" to 40,"quarantacinque" to 45,"sessanta" to 60)
    fun duration(text: String): Int? {
        val s=NluText.normalize(text).text
        if (s in listOf("mezz ora","mezza ora")) return 30
        if (s in listOf("un quarto d ora","un quarto di ora")) return 15
        val match=Regex("^(\\d+|[\\p{L}]+) (ora|ore|minuto|minuti)(?: e (mezza|\\d+|[\\p{L}]+)(?: minuti?)?)?$").matchEntire(s) ?: return null
        fun num(v:String)=v.toIntOrNull() ?: numbers[v]
        val n=num(match.groupValues[1]) ?: return null
        val hour=match.groupValues[2] in listOf("ora","ore")
        val extra=match.groupValues[3]
        val rest=if (extra.isEmpty()) 0 else if (extra=="mezza" && hour) 30 else num(extra) ?: return null
        return (n.toLong()*(if(hour)60 else 1)+rest).takeIf { it in 1..1440 }?.toInt()
    }
    fun map(original: String, pred: NluPrediction, normalized: NluInput): NluMapped {
        // A whole-command match is stronger evidence than an uncalibrated
        // mode score or spurious model spans for these simple requests.
        NluSimpleService.match(normalized.text)?.let { category ->
            return NluMapped(
                AiRouteIntent(destination=null,avoidHighways=false,curvyLevel=CurvyLevel.LOW,
                    isRoundTrip=false,maxDurationMin=null,asphaltOnly=true,transcript=original,
                    rawSttTranscript=original,poiCategory=category,serviceAlongRoute=false),
                listOf("Servizio $category: ricerca nelle vicinanze riconosciuta dal comando"),pred
            )
        }
        require(pred.modeConfidence>=.70) { "Richiesta incerta: ripeti il comando." }
        val tags=pred.tags.toMutableSet()
        val review=mutableListOf<String>()
        val active=pred.spans.filter { it.role!="REJECTED_LOCATION" }
        val rejected=pred.spans.filter { it.role=="REJECTED_LOCATION" }
        fun of(r:String)=active.filter { it.role==r }
        fun name(span:NluSpan)=normalized.restore(original,span).text.trim()
        fun clear(t:String,why:String) { if(tags.remove(t)) review.add(why) }
        fun add(t:String,why:String) { if(tags.add(t)) review.add(why) }
        if ("NO_ACTION" in tags) return NluMapped(AiRouteIntent(null,false,CurvyLevel.LOW,false,null,
            transcript=original,rawSttTranscript=original,noAction=true),emptyList())
        val d=of("DESTINATION")
        val w=of("WAYPOINT")
        val stop=of("STOP_LOCATION")
        val dur=of("DURATION")
        val point="POINT_TO_POINT" in tags
        val loop="ROUND_TRIP" in tags
        val near="NEARBY_SERVICE" in tags
        require(d.size==(if(point)1 else 0) && w.size<=8 && stop.size<=1 && dur.size<=1) { "Destinazione, tappe o sosta ambigue: ripeti la richiesta." }
        require(active.none { a -> rejected.any { b -> NluText.normalize(name(a)).text==NluText.normalize(name(b)).text } }) {
            "Una località è sia richiesta sia rifiutata. Ripeti il comando."
        }
        NluSimpleService.categoryAtDestination(normalized.text,pred)?.let { category ->
            add("POI_"+category.uppercase(Locale.ROOT),"Servizio $category richiesto nella località indicata")
            clear("SERVICE_ALONG_ROUTE","Ricerca diretta nella località indicata, non sosta lungo il percorso")
            clear("MIDPOINT","La ricerca diretta non prevede una sosta a metà strada")
        }
        val poi=tags.singleOrNull { it.startsWith("POI_") }?.removePrefix("POI_")?.lowercase(Locale.ROOT)
        if (near && poi!=null && active.isEmpty()) clear("SERVICE_ALONG_ROUTE","Ricerca nelle vicinanze")
        if (point && poi!=null && "SERVICE_ALONG_ROUTE" in tags && stop.size==1) clear("MIDPOINT","Sosta in località esplicita")
        if (point && "AVOID_BAD_WEATHER" in tags && poi==null && d.size==1 && stop.isEmpty()) clear("SERVICE_ALONG_ROUTE","Preferenza meteo senza servizio")
        require(!near || (active.isEmpty() && poi!=null && "SERVICE_ALONG_ROUTE" !in tags)) { "Ricerca nelle vicinanze incoerente." }
        require(stop.isEmpty() || (poi!=null && "SERVICE_ALONG_ROUTE" in tags && "MIDPOINT" !in tags)) { "Località di sosta incerta." }
        require("SERVICE_ALONG_ROUTE" !in tags || poi!=null) { "Indica quale servizio cercare." }
        require("MIDPOINT" !in tags || "SERVICE_ALONG_ROUTE" in tags) { "Indica il servizio a metà percorso." }
        require("HIGHWAY_THRESHOLD" !in tags || ("AVOID_HIGHWAYS" in tags && dur.size==1 && point)) { "Condizione autostradale incerta." }
        // Only explicit, narrowly recognized permissions override the safe asphalt default.
        // Remove entity names before matching words such as "parco" or "strada".
        val masked=StringBuilder(normalized.text)
        pred.spans.asReversed().forEach { masked.replace(it.start,it.end," ".repeat(it.end-it.start)) }
        val s=masked.toString().replace(Regex("\\s+")," ").trim()
        val surfaceAllow=Regex("\\b(?:accetto(?: anche)?|va bene(?: anche)?|usa pure|puoi includere|non mi dispiace|non mi dà fastidio|non voglio evitare) (?:i |le |lo |la |qualche |dei )?(?:tratti sterrati|sterrato|strade bianche|ghiaia)\\b").containsMatchIn(s)
        val surfaceDeny=Regex("\\b(?:evita|escludi|niente|non accetto|non voglio|senza) (?:i |le |lo |la )?(?:tratti sterrati|sterrato|strade bianche|ghiaia)\\b").containsMatchIn(s) &&
            !Regex("\\bnon voglio evitare\\b").containsMatchIn(s)
        require(!(surfaceAllow && surfaceDeny)) { "Vincolo sullo sterrato ambiguo: conferma con un nuovo comando." }
        val ambiguousSurface=Regex("\\b(?:forse|se|non so|non sono sicuro|non accetto|non va bene|non puoi|non usare)\\b").containsMatchIn(s)
        val asphalt=!surfaceAllow || surfaceDeny || ambiguousSurface
        if (asphalt != ("ASPHALT_ONLY" in tags)) review.add(if(asphalt) "Asfalto mantenuto per prudenza" else "Sterrato esplicitamente autorizzato")
        val hwAllow=Regex("\\b(?:usa pure|prendi pure|non evitare|non escludere) (?:l |la |le )?autostrad[ae]\\b").containsMatchIn(s)
        val hwDeny=Regex("\\b(?:non voglio|niente|evita|escludi|senza) (?:l |la |le )?autostrad[ae]\\b").containsMatchIn(s.replace(Regex("\\bnon (?:evitare|escludere)\\b"),"consenti"))
        require(!(hwAllow && hwDeny)) { "Vincolo autostradale ambiguo." }
        if ("HIGHWAY_THRESHOLD" !in tags) {
            if (hwAllow) clear("AVOID_HIGHWAYS","Autostrada esplicitamente consentita")
            if (hwDeny) add("AVOID_HIGHWAYS","Autostrada esplicitamente esclusa")
        }
        // Add an unambiguous tourist category only with an explicit request verb,
        // never infer from a place name or a negated/contrasting phrase.
        if (point || loop) {
            val negation=Regex("\\b(?:non|niente|senza|anziché|invece|tranne|evita|escludi)\\b").containsMatchIn(s)
            if (!negation && Regex("\\b(?:mostrami|suggerisci|suggeriscimi|cerca|visitare|vedere|scoprire|trovami|fammi vedere)\\b").containsMatchIn(s)) {
                val dictionary=mapOf("cascata" to "cascat[ae]","spiaggia" to "spiagg(?:ia|e)","parco" to "parc(?:o|hi)",
                    "giardino" to "giardin[oi]","castello" to "castell[oi]","museo" to "muse[oi]",
                    "belvedere" to "belvedere","lago" to "lag(?:o|hi)","vetta" to "vett[ae]",
                    "monumento" to "monument[oi]","riserva" to "riserv[ae]","attrazione" to "attrazion[ei]",
                    "rovine" to "rovin[ae]","terme_naturali" to "terme naturali","archeologia" to "sit[oi] archeologic[oi]")
                val matched=dictionary.filterValues { Regex("\\b(?:$it)\\b").containsMatchIn(s) }.keys
                val inferred=tags.filter { it.startsWith("TOURIST_") }.map { it.removePrefix("TOURIST_").lowercase(Locale.ROOT) }
                if (matched.size==1 && (inferred.isEmpty() || inferred.all { it in matched })) {
                    add("TOURIST_"+matched.single().uppercase(Locale.ROOT),"Categoria turistica esplicita")
                }
            }
        }
        // The current route comparison uses a maximum trip duration, not a minimum saving.
        if ("HIGHWAY_THRESHOLD" in tags) {
            require(!Regex("\\b(?:risparmi\\w*|guadagn\\w*)\\b").containsMatchIn(s) &&
                Regex("\\b(?:più di|oltre|supera|superiamo|massimo|entro|impieg\\w*)\\b").containsMatchIn(s)) {
                "Specifica la durata massima del viaggio: la soglia di risparmio non è supportata dal pilot."
            }
        }
        val duration=dur.singleOrNull()?.let { duration(name(it)) ?: error("Durata non riconosciuta: usa ore o minuti.") }
        require(duration==null || loop || "HIGHWAY_THRESHOLD" in tags) { "Durata del viaggio ambigua." }
        val curve=when {
            "CURVY_HIGH" in tags -> CurvyLevel.HIGH
            "CURVY_MEDIUM" in tags -> CurvyLevel.MEDIUM
            else -> CurvyLevel.LOW
        }
        val tourist=tags.filter { it.startsWith("TOURIST_") }.map { it.removePrefix("TOURIST_").lowercase(Locale.ROOT) }
        require(tourist.all { it in MotoAiRouteParser.VALID_TOURIST_CATEGORIES })
        return NluMapped(AiRouteIntent(destination=d.singleOrNull()?.let(::name),avoidHighways="AVOID_HIGHWAYS" in tags,
            curvyLevel=curve,isRoundTrip=loop,maxDurationMin=duration,waypoints=w.map(::name),
            preferHairpins="PREFER_HAIRPINS" in tags,asphaltOnly=asphalt,touristCategories=tourist,
            avoidBadWeather="AVOID_BAD_WEATHER" in tags,transcript=original,rawSttTranscript=original,
            poiCategory=poi,poiStopLocation=stop.singleOrNull()?.let(::name) ?: if ("MIDPOINT" in tags) "MIDPOINT" else null,
            serviceAlongRoute="SERVICE_ALONG_ROUTE" in tags),review)
    }
}
