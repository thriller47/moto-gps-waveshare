package com.motogps.android.ai

/**
 * Deterministic interpretation of simple affirmative service requests.
 * Match the entire normalized command, never a keyword inside a route.
 * A named search center must already be an exact model destination span.
 * No fuzzy spelling, negation, conditions or multiple requests.
 */
internal object NluSimpleService {
    private val fuel = Regex(
        "(?:per favore )?(?:" +
            "(?:mi serve|mi occorre|ho bisogno di) (?:benzina|carburante|gasolio|un benzinaio|un distributore(?: di benzina| di carburante)?)" +
            "|(?:devo|vorrei|voglio) fare (?:benzina|rifornimento|il pieno)" +
            "|(?:cerca|cercami|trova|trovami|mostrami) (?:un |il )?(?:benzinaio|distributore(?: di benzina| di carburante)?|stazione di servizio)" +
            ")(?: (?:vicino|qui vicino|vicino a me|nelle vicinanze|intorno a me|nei dintorni|più vicino))?(?: per favore| grazie)?"
    )

    private val courtesyPrefix = "(?:per favore )?"
    private val courtesySuffix = "(?: per favore| grazie)?"
    private val nearbySuffix = "(?: (?:vicino|qui vicino|vicino a me|nelle vicinanze|intorno a me|nei dintorni|più vicino))?"
    private val implicit = mapOf(
        "restaurant" to "(?:ho fame|(?:voglio|vorrei|devo) mangiare(?: qualcosa)?|(?:voglio|vorrei|devo) (?:pranzare|cenare)|(?:mi serve|mi occorre|vorrei) (?:un ristorante|qualcosa da mangiare))",
        "cafe" to "(?:(?:voglio|vorrei) (?:bere |prendere )?un caffè|(?:mi serve|mi occorre) un caffè)",
        "hotel" to "(?:(?:voglio|vorrei|devo) dormire|(?:un )?posto dove dormire|(?:mi serve|mi occorre|vorrei) (?:un hotel|un albergo|un posto dove dormire)|(?:devo|voglio|vorrei) trovare (?:un hotel|un albergo|un posto dove dormire))"
    )
    private val nearby = implicit.mapValues { (_, body) ->
        Regex(courtesyPrefix + body + nearbySuffix + courtesySuffix)
    }
    private val explicit = mapOf(
        "restaurant" to "(?:(?:un |il )?ristorante|ristoranti|(?:una |la )?trattoria)",
        "cafe" to "(?:(?:un |il )?caff[eèé]|(?:una |la )?caffetteria)",
        "bar" to "(?:un |il )?bar",
        "hotel" to "(?:un |l )?(?:hotel|albergo)",
        "fuel" to "(?:(?:un |il )?benzinaio|(?:un |il )?distributore(?: di benzina| di carburante)?|(?:una |la )?stazione di servizio)"
    )
    private val searchVerb = "(?:cerca|cerco|cercami|trova|trovami|mostrami|voglio trovare|vorrei trovare|devo trovare)"
    private val anchored = explicit.mapValues { (category, noun) ->
        val direct = "$searchVerb $noun"
        val body = implicit[category]?.let { "(?:$it|$direct)" } ?: direct
        Regex(courtesyPrefix + body + " (?:a|ad|in) ")
    }

    // Reuse the exact explicit service vocabulary already used for a named
    // town. Only a complete affirmative request without a town/route clause
    // may bypass uncertain model output.
    private val explicitNearby = explicit.mapValues { (_, noun) ->
        Regex(courtesyPrefix + "$searchVerb $noun" + nearbySuffix + courtesySuffix)
    }

    fun match(normalized: String): String? =
        if (fuel.matches(normalized)) "fuel"
        else nearby.entries.singleOrNull { it.value.matches(normalized) }?.key
            ?: explicitNearby.entries.singleOrNull { it.value.matches(normalized) }?.key

    /** Never guess the locality or discard a real waypoint, constraint or rejection. */
    fun categoryAtDestination(normalized: String, pred: NluPrediction): String? {
        if (pred.modeConfidence < .70 || "POINT_TO_POINT" !in pred.tags) return null
        val dest = pred.spans.singleOrNull()?.takeIf { it.role=="DESTINATION" } ?: return null
        if (dest.start <= 0 || dest.end <= dest.start || dest.end > normalized.length ||
            normalized.substring(dest.start,dest.end)!=dest.text) return null
        val tail = normalized.substring(dest.end)
        if (tail !in listOf("", " grazie", " per favore")) return null
        // Disallow obvious clause markers even if the encoder erroneously included
        // them in the locality span. Photon still validates the actual place name.
        if (Regex("\\b(?:non|ma|poi|oppure|anzi|passando|evitando|senza|se|prima|dopo|lungo|grazie)\\b").containsMatchIn(dest.text)) return null
        val prefix = normalized.substring(0,dest.start)
        val category = anchored.entries.singleOrNull { it.value.matches(prefix) }?.key ?: return null
        // The entire command explicitly identifies the search town, not a
        // journey with a stop. Only these two spurious stop tags may be repaired.
        val allowed = setOf("POINT_TO_POINT","CURVY_LOW","ASPHALT_ONLY",
            "SERVICE_ALONG_ROUTE","MIDPOINT","POI_"+category.uppercase(java.util.Locale.ROOT))
        if (pred.tags.any { it !in allowed }) return null
        return category
    }
}
