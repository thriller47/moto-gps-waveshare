package com.motogps.android.ai

import org.json.JSONObject
import java.text.Normalizer
import kotlin.math.roundToInt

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
    val poiCategory: String? = null,
    val poiStopLocation: String? = null,
    val serviceAlongRoute: Boolean = false,
    val noAction: Boolean = false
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

data class AiCopilotChoice(
    val selectedDnaIds: List<String>,
    val copilotNote: String? = null
)

/**
 * Tolerant JSON parser extracting Valhalla motorcycle routing intents and Level 2
 * exploratory Copilot selections from Gemma 4 E2B output.
 * Uses the project's built-in `org.json` parser with no duplicate serialization dependencies.
 */
object MotoAiRouteParser {
    private val MARKDOWN_FENCE_REGEX = Regex("""```(?:json)?\s*""", RegexOption.IGNORE_CASE)
    private val WAYPOINT_SPLIT_REGEX = Regex("""\s*(?:,|;|->|→)\s*""")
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

    fun parse(rawOutput: String): Result<AiRouteIntent> = runCatching {
        val cleanedJson = extractJsonObject(rawOutput)
        val json = JSONObject(cleanedJson)

        val transcript = extractOptionalString(json, "transcript", "spoken_text", "spokenText")
        val destination = extractOptionalString(json, "destination")
        val avoidHighways = extractBoolean(json, "avoid_highways", "avoidHighways", default = false)
        val curvyLevel = parseCurvyLevel(extractOptionalString(json, "curvy_level", "curvyLevel"))
        val isRoundTrip = extractBoolean(json, "is_round_trip", "isRoundTrip", default = false)
        val maxDurationMin = extractPositiveInt(json, "max_duration_min", "maxDurationMin")
        val waypoints = normalizeWaypoints(
            rawItems = extractStringList(json, "waypoints"),
            destination = destination
        )
        val preferHairpins = extractBoolean(json, "prefer_hairpins", "preferHairpins", default = false)
        val asphaltOnly = extractBoolean(json, "asphalt_only", "asphaltOnly", default = true)
        val touristCategories = normalizeTouristCategories(
            extractStringList(json, "tourist_categories", "touristCategories")
        )
        val avoidBadWeather = extractBoolean(
            json,
            "avoid_bad_weather",
            "avoidBadWeather",
            "avoid_rain",
            "avoidRain",
            default = false
        )
        val poiCategory = normalizePoiCategory(
            extractOptionalString(json, "poiCategory", "poi_category", "poiQuery", "poi_query")
        )
        val rawServiceAlongRoute = extractBoolean(
            json,
            "serviceAlongRoute",
            "service_along_route",
            default = false
        )
        val rawPoiStopLocation = extractOptionalString(
            json,
            "poiStopLocation",
            "poi_stop_location",
            "stopLocation",
            "stop_location"
        )
        val poiStopLocation = when {
            poiCategory == null || (!isRoundTrip && destination.isNullOrBlank()) -> null
            rawPoiStopLocation != null -> normalizePoiStopLocation(
                raw = rawPoiStopLocation,
                destination = destination,
                waypoints = waypoints
            )
            rawServiceAlongRoute && waypoints.isEmpty() -> "MIDPOINT"
            else -> null
        }
        val serviceAlongRoute = rawServiceAlongRoute ||
            (poiStopLocation != null && poiCategory != null && (isRoundTrip || !destination.isNullOrBlank()))

        AiRouteIntent(
            destination = destination,
            avoidHighways = avoidHighways,
            curvyLevel = curvyLevel,
            isRoundTrip = isRoundTrip,
            maxDurationMin = maxDurationMin,
            waypoints = waypoints,
            preferHairpins = preferHairpins,
            asphaltOnly = asphaltOnly,
            touristCategories = touristCategories,
            avoidBadWeather = avoidBadWeather,
            transcript = transcript,
            poiCategory = poiCategory,
            poiStopLocation = poiStopLocation,
            serviceAlongRoute = serviceAlongRoute,
            noAction = extractBoolean(json, "noAction", "no_action", default = false)
        )
    }

    internal fun normalizePoiStopLocation(
        raw: String?,
        destination: String?,
        waypoints: List<String> = emptyList()
    ): String? {
        val cleaned = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (cleaned.equals("null", ignoreCase = true)) return null
        val folded = Normalizer.normalize(cleaned.lowercase(), Normalizer.Form.NFKD)
            .replace(COMBINING_MARKS_REGEX, "")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
        if (folded in setOf(
                "midpoint",
                "mid point",
                "meta strada",
                "a meta strada",
                "lungo il percorso",
                "lungo la strada",
                "strada facendo"
            )
        ) {
            return "MIDPOINT"
        }
        val normalizedDest = destination?.trim()
        if (!normalizedDest.isNullOrEmpty() &&
            cleaned.equals(normalizedDest, ignoreCase = true) &&
            waypoints.isEmpty()
        ) {
            return null
        }
        return cleaned
    }

    /**
     * Parses unambiguous positive Italian service requests directly from raw text/STT ONLY as a
     * fallback when Gemma JSON parsing fails completely or leaves individual fields `null`/blank.
     */
    internal fun fallbackFromRawRequest(request: String?): AiRouteIntent? {
        val phrase = request?.trim()?.trimEnd('.', '!', '?')?.trim() ?: return null
        val townPattern = """[\p{L}][\p{L}'’ -]{0,59}"""
        fun literalTown(value: String): String? {
            val town = value.trim()
            val normalized = Normalizer.normalize(town.lowercase(), Normalizer.Form.NFKD)
                .replace(COMBINING_MARKS_REGEX, "")
            if (Regex("""\b(non|senza|ma|oppure|anzi|e|o|passando|via|vicino|qui|me|casa|strada|meta|percorso)\b""")
                    .containsMatchIn(normalized)
            ) {
                return null
            }
            return town.takeIf { it.isNotBlank() }
        }

        val named = Regex(
            """^(?:(?:cerca(?:mi)?|trova(?:mi)?|vorrei|cerco|portami\s+a)\s+)?(?:un[oa]?\s+|una\s+)?(ristorante|pizzeria|trattoria|osteria|hotel|albergo|motel|bar|caffetteria|benzinaio|distributore)\s+(?:vicino\s+)?(?:a|ad|in)\s+($townPattern)$""",
            RegexOption.IGNORE_CASE
        ).matchEntire(phrase)
        if (named != null) {
            val category = normalizePoiCategory(named.groupValues[1]) ?: return null
            val town = literalTown(named.groupValues[2]) ?: return null
            return AiRouteIntent(
                destination = town,
                avoidHighways = false,
                curvyLevel = CurvyLevel.MEDIUM,
                isRoundTrip = false,
                maxDurationMin = null,
                waypoints = emptyList(),
                transcript = phrase,
                poiCategory = category,
                poiStopLocation = null,
                serviceAlongRoute = false,
                noAction = false
            )
        }

        val mealStop = Regex(
            """^(?:(?:voglio|vorrei)\s+andare|andiamo|andare|portami|portaci)\s+(?:a|ad|in)\s+($townPattern?)\s*(?:,|\s+e)\s*(?:di\s+)?(?:mi\s+fermo|fermiamoci|fermarci|fermarmi|fermarsi|fermandomi|fermandoci|facciamo\s+una\s+sosta|faccio\s+una\s+sosta)\s+(?:a|per)\s+(?:mangiare(?:\s+qualcosa|\s+una\s+pizza)?|pranzare|cenare)\s+(?:a\s+met[àa]\s+strada|lungo\s+il\s+percorso)$""",
            RegexOption.IGNORE_CASE
        ).matchEntire(phrase)
        if (mealStop != null) {
            val town = literalTown(mealStop.groupValues[1]) ?: return null
            return AiRouteIntent(
                destination = town,
                avoidHighways = false,
                curvyLevel = CurvyLevel.MEDIUM,
                isRoundTrip = false,
                maxDurationMin = null,
                waypoints = emptyList(),
                transcript = phrase,
                poiCategory = "restaurant",
                poiStopLocation = "MIDPOINT",
                serviceAlongRoute = true,
                noAction = false
            )
        }
        return null
    }

    /**
     * Fills ONLY `null`/blank fields (`destination`, `waypoints`, `poiCategory`, `poiStopLocation`)
     * from unambiguous Italian patterns in [request]. Any value already extracted or phonetically
     * corrected by Gemma 4 E2B is strictly preserved and never overwritten by raw STT text.
     */
    internal fun repairExplicitService(intent: AiRouteIntent, request: String?): AiRouteIntent {
        val fallback = fallbackFromRawRequest(request) ?: return intent
        val preservedDestination = intent.destination?.trim()?.takeIf { it.isNotEmpty() }
        val preservedCategory = intent.poiCategory?.trim()?.takeIf { it.isNotEmpty() }
        val preservedStop = intent.poiStopLocation?.trim()?.takeIf { it.isNotEmpty() }
        val preservedWaypoints = intent.waypoints.ifEmpty { fallback.waypoints }

        val finalDestination = preservedDestination ?: fallback.destination
        val finalCategory = preservedCategory ?: fallback.poiCategory
        val finalStop = preservedStop ?: fallback.poiStopLocation
        val recoveredAny = preservedDestination == null ||
            preservedCategory == null ||
            (fallback.poiStopLocation != null && preservedStop == null)

        if (!recoveredAny && intent.hasRouteTarget) {
            return intent
        }

        return intent.copy(
            destination = finalDestination,
            poiCategory = finalCategory,
            poiStopLocation = finalStop,
            isRoundTrip = if (preservedDestination == null) false else intent.isRoundTrip,
            serviceAlongRoute = intent.serviceAlongRoute ||
                (finalStop != null && (intent.isRoundTrip || !finalDestination.isNullOrBlank())),
            noAction = false,
            waypoints = preservedWaypoints
        )
    }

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

    /**
     * Parses Gemma 4 E2B's Level 2 Copilot response (`selectedDnaIds` + `copilotNote`),
     * validating every ID strictly against [validIds]. Fails if no valid IDs remain so callers
     * can trigger the Level 1 fallback silently.
     */
    fun parseCopilotSelection(
        rawOutput: String,
        validIds: Set<String>
    ): Result<AiCopilotChoice> = runCatching {
        val validByUpper = validIds
            .mapNotNull { id -> id.trim().takeIf(String::isNotEmpty)?.let { it.uppercase() to it } }
            .toMap()
        require(validByUpper.isNotEmpty()) { "Nessun candidato DNA disponibile" }

        val cleanedJson = extractJsonObject(rawOutput)
        val json = JSONObject(cleanedJson)
        val rawIds = extractStringList(json, "selectedDnaIds", "selected_dna_ids")
        val selected = LinkedHashSet<String>()
        for (rawId in rawIds) {
            for (part in rawId.split(WAYPOINT_SPLIT_REGEX)) {
                val canonical = validByUpper[part.trim().uppercase()] ?: continue
                selected.add(canonical)
            }
        }
        require(selected.isNotEmpty()) {
            "Nessun ID DNA valido selezionato dal modello"
        }
        val note = extractOptionalString(json, "copilotNote", "copilot_note")
            ?.take(140)
        AiCopilotChoice(
            selectedDnaIds = selected.toList(),
            copilotNote = note
        )
    }

    internal fun extractJsonObject(rawOutput: String): String {
        val stripped = rawOutput
            .replace(MARKDOWN_FENCE_REGEX, "")
            .replace("```", "")
            .trim()
        val firstBrace = stripped.indexOf('{')
        val lastBrace = stripped.lastIndexOf('}')
        require(firstBrace >= 0 && lastBrace > firstBrace) {
            "Nessun oggetto JSON valido trovato nell'output del modello"
        }
        return stripped.substring(firstBrace, lastBrace + 1)
    }

    internal fun normalizeWaypoints(
        rawItems: List<String>,
        destination: String?
    ): List<String> {
        val normalizedDestination = destination?.trim()?.takeIf { it.isNotEmpty() }
        val result = ArrayList<String>(rawItems.size)
        for (raw in rawItems) {
            for (part in raw.split(WAYPOINT_SPLIT_REGEX)) {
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

    private fun extractOptionalString(json: JSONObject, vararg keys: String): String? {
        for (key in keys) {
            if (!json.has(key) || json.isNull(key)) continue
            val value = json.opt(key) ?: continue
            if (value === JSONObject.NULL) continue
            val text = value.toString().trim()
            if (text.isNotEmpty() && !text.equals("null", ignoreCase = true)) {
                return text
            }
        }
        return null
    }

    private fun extractStringList(json: JSONObject, vararg keys: String): List<String> {
        for (key in keys) {
            if (!json.has(key) || json.isNull(key)) continue
            val array = json.optJSONArray(key) ?: continue
            val items = ArrayList<String>(array.length())
            for (i in 0 until array.length()) {
                if (array.isNull(i)) continue
                val raw = array.opt(i) ?: continue
                if (raw === JSONObject.NULL) continue
                val trimmed = raw.toString().trim()
                if (trimmed.isNotEmpty() && !trimmed.equals("null", ignoreCase = true)) {
                    items.add(trimmed)
                }
            }
            return items
        }
        return emptyList()
    }

    private fun extractBoolean(json: JSONObject, vararg keys: String, default: Boolean): Boolean {
        for (key in keys) {
            if (!json.has(key) || json.isNull(key)) continue
            val raw = json.opt(key)
            if (raw is Boolean) return raw
            if (raw is Number) return raw.toInt() != 0
            if (raw is String) {
                when (raw.trim().lowercase()) {
                    "true", "1", "yes", "si", "sì" -> return true
                    "false", "0", "no" -> return false
                    else -> Unit
                }
            }
        }
        return default
    }

    private fun extractPositiveInt(json: JSONObject, vararg keys: String): Int? {
        for (key in keys) {
            if (!json.has(key) || json.isNull(key)) continue
            val raw = json.opt(key)
            val value = if (raw is Int) {
                raw
            } else if (raw is Long) {
                raw.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
            } else if (raw is Number) {
                raw.toDouble().takeIf { it.isFinite() }?.roundToInt()
            } else if (raw is String) {
                raw.trim().toDoubleOrNull()?.takeIf { it.isFinite() }?.roundToInt()
            } else {
                null
            }
            if (value != null) {
                return value.takeIf { it > 0 }
            }
        }
        return null
    }

    private fun parseCurvyLevel(raw: String?): CurvyLevel = when (raw?.trim()?.lowercase()) {
        "low", "basso" -> CurvyLevel.LOW
        "high", "alto" -> CurvyLevel.HIGH
        "medium", "med", "moderate", "medio" -> CurvyLevel.MEDIUM
        else -> CurvyLevel.MEDIUM
    }
}
