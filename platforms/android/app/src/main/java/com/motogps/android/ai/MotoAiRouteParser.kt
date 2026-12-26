package com.motogps.android.ai

import java.text.Normalizer

enum class CurvyLevel(val labelIt: String) {
    LOW("Basso (diretto)"),
    MEDIUM("Medio (touring)"),
    HIGH("Alto (curve e passi)")
}

data class AiRouteIntent(
    val destination: String?,
    val avoidHighways: Boolean,
    val curvyLevel: CurvyLevel,
    val isRoundTrip: Boolean,
    val maxDurationMin: Int?,
    val waypoints: List<String> = emptyList(),
    val preferHairpins: Boolean = false,
    val asphaltOnly: Boolean = true,
    val touristCategories: List<String> = emptyList(),
    val avoidBadWeather: Boolean = false,
    val transcript: String? = null,
    val rawSttTranscript: String? = null,
    val poiCategory: String? = null,
    val poiStopLocation: String? = null,
    val serviceAlongRoute: Boolean = false,
    val noAction: Boolean = false,
    /** Explicit indicative road-loop distance; never interpreted as minutes. */
    val targetDistanceKm: Int? = null,
    val nearbyNamedAnchor: Boolean = false,
    /** Geographic centre bearing of an explicitly oriented circular request. */
    val roundTripOrientationDegrees: Int? = null
) {
    val hasRouteTarget: Boolean
        get() = !noAction && (isRoundTrip || !destination.isNullOrBlank() || poiCategory != null)

    val isIntermediatePoiStop: Boolean
        get() = poiCategory != null && !destination.isNullOrBlank() &&
            (!poiStopLocation.isNullOrBlank() || waypoints.isNotEmpty() || serviceAlongRoute)

    val isRoundTripPoiStop: Boolean
        get() = isRoundTrip && poiCategory != null

    val supportsHighwayComparison: Boolean
        get() = !noAction && !isRoundTrip && avoidHighways &&
            maxDurationMin != null && !destination.isNullOrBlank()

    val deferredService: Boolean
        get() = poiCategory != null &&
            (isRoundTrip || (!destination.isNullOrBlank() &&
                (serviceAlongRoute || !poiStopLocation.isNullOrBlank() || waypoints.isNotEmpty())))
}

/** Shared navigation schema and POI vocabulary. No generated text parser. */
object MotoAiRouteParser {
    private val WAYPOINT_SPLIT_REGEX = Regex("""\s*(?:,|;|->|→)\s*""")
    private val WAYPOINT_DELIMITER_REGEX = Regex("""\s*(?:;|->|→)\s*""")
    private val COMBINING_MARKS_REGEX = Regex("""\p{M}+""")
    private val WHITESPACE_REGEX = Regex("""\s+""")

    val VALID_TOURIST_CATEGORIES: Set<String> = setOf(
        "belvedere",
        "vetta",
        "cascata",
        "castello",
        "lago",
        "spiaggia",
        "terme_naturali",
        "rovine",
        "archeologia",
        "monumento",
        "museo",
        "parco",
        "giardino",
        "riserva",
        "attrazione"
    )

    val VALID_POI_CATEGORIES: Set<String> = setOf(
        "restaurant",
        "bar",
        "cafe",
        "hotel",
        "fuel"
    )

    private val POI_CATEGORY_SYNONYMS: Map<String, String> = mapOf(
        // restaurant
        "restaurant" to "restaurant",
        "restaurants" to "restaurant",
        "ristorante" to "restaurant",
        "ristoranti" to "restaurant",
        "pizzeria" to "restaurant",
        "pizzerie" to "restaurant",
        "trattoria" to "restaurant",
        "trattorie" to "restaurant",
        "osteria" to "restaurant",
        "osterie" to "restaurant",
        "fast food" to "restaurant",
        "fastfood" to "restaurant",
        "tavola calda" to "restaurant",
        "paninoteca" to "restaurant",
        "mangiare" to "restaurant",
        // bar
        "bar" to "bar",
        "pub" to "bar",
        "birreria" to "bar",
        "birrerie" to "bar",
        "enoteca" to "bar",
        // cafe
        "cafe" to "cafe",
        "caffe" to "cafe",
        "caffetteria" to "cafe",
        "caffetterie" to "cafe",
        "pasticceria" to "cafe",
        "pasticcerie" to "cafe",
        "coffee" to "cafe",
        "coffee shop" to "cafe",
        // hotel
        "hotel" to "hotel",
        "motel" to "hotel",
        "albergo" to "hotel",
        "alberghi" to "hotel",
        "pensione" to "hotel",
        "pensioni" to "hotel",
        "ostello" to "hotel",
        "ostelli" to "hotel",
        "affittacamere" to "hotel",
        "b&b" to "hotel",
        "b & b" to "hotel",
        "b e b" to "hotel",
        "bnb" to "hotel",
        "bed and breakfast" to "hotel",
        "bed & breakfast" to "hotel",
        "chalet" to "hotel",
        "alloggio" to "hotel",
        "alloggi" to "hotel",
        "dormire" to "hotel",
        // fuel
        "fuel" to "fuel",
        "gas station" to "fuel",
        "petrol" to "fuel",
        "petrol station" to "fuel",
        "benzinaio" to "fuel",
        "benzinai" to "fuel",
        "distributore" to "fuel",
        "distributori" to "fuel",
        "distributore di benzina" to "fuel",
        "distributore benzina" to "fuel",
        "distributori benzina" to "fuel",
        "distributore di carburante" to "fuel",
        "distributore carburante" to "fuel",
        "distributori carburante" to "fuel",
        "stazione di servizio" to "fuel",
        "stazioni di servizio" to "fuel",
        "area di servizio" to "fuel",
        "carburante" to "fuel",
        "rifornimento" to "fuel",
        "benzina" to "fuel",
        "gasolio" to "fuel",
        "diesel" to "fuel"
    )

    /**
     * Normalizes English/Italian everyday service POI terms onto the strict SQLite
     * `photon-italy-v2.sqlite` (`poi_places`) whitelist:
     * `{"restaurant", "bar", "cafe", "hotel", "fuel"}`.
     */
    fun normalizePoiCategory(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.equals("null", ignoreCase = true)) return null
        val folded = Normalizer.normalize(trimmed.lowercase(), Normalizer.Form.NFKD)
            .replace(COMBINING_MARKS_REGEX, "")
            .replace("'", "")
            .replace("’", "")
            .replace('-', ' ')
            .replace('_', ' ')
            .replace(WHITESPACE_REGEX, " ")
            .trim()
        POI_CATEGORY_SYNONYMS[folded]?.let { return it }
        val withoutArticle = folded
            .removePrefix("un ")
            .removePrefix("una ")
            .removePrefix("uno ")
            .removePrefix("il ")
            .removePrefix("lo ")
            .removePrefix("la ")
            .trim()
        POI_CATEGORY_SYNONYMS[withoutArticle]?.let { return it }
        return if (withoutArticle in VALID_POI_CATEGORIES) withoutArticle else null
    }

    fun poiCategoryDisplayLabel(category: String): String = when (category) {
        "restaurant" -> "Ristorante"
        "bar" -> "Bar"
        "cafe" -> "Caffè"
        "hotel" -> "Hotel"
        "fuel" -> "Distributore"
        else -> category
    }

    fun poiCategoryNotFoundMessage(category: String): String = when (category) {
        "fuel" -> "Nessun distributore trovato nelle vicinanze offline"
        "restaurant" -> "Nessun ristorante trovato nelle vicinanze offline"
        "bar" -> "Nessun bar trovato nelle vicinanze offline"
        "cafe" -> "Nessun caffè trovato nelle vicinanze offline"
        "hotel" -> "Nessun hotel trovato nelle vicinanze offline"
        else -> "Nessun POI trovato nelle vicinanze offline"
    }

    internal fun normalizeWaypoints(
        rawItems: List<String>,
        destination: String?
    ): List<String> {
        val normalizedDestination = destination?.trim()?.takeIf { it.isNotEmpty() }
        val result = ArrayList<String>(rawItems.size)
        for (raw in rawItems) {
            for (part in raw.split(WAYPOINT_DELIMITER_REGEX)) {
                val cleaned = part.trim()
                if (cleaned.isEmpty() || cleaned.equals("null", ignoreCase = true)) continue
                if (normalizedDestination != null &&
                    cleaned.equals(normalizedDestination, ignoreCase = true)
                ) {
                    continue
                }
                if (result.lastOrNull()?.equals(cleaned, ignoreCase = true) == true) {
                    continue
                }
                result.add(cleaned)
            }
        }
        return result
    }

    internal fun normalizeTouristCategories(rawItems: List<String>): List<String> {
        if (rawItems.isEmpty()) return emptyList()
        val seen = LinkedHashSet<String>()
        for (raw in rawItems) {
            for (part in raw.split(WAYPOINT_SPLIT_REGEX)) {
                val candidate = part.trim().lowercase().replace(' ', '_')
                if (candidate in VALID_TOURIST_CATEGORIES) {
                    seen.add(candidate)
                }
            }
        }
        return seen.toList()
    }

}
