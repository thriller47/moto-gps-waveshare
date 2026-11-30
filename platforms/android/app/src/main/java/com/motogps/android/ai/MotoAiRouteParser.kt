package com.motogps.android.ai

import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale
import kotlin.math.min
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
    val rawSttTranscript: String? = null,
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
    private val WAYPOINT_DELIMITER_REGEX = Regex("""\s*(?:;|->|→)\s*""")
    private val COMBINING_MARKS_REGEX = Regex("""\p{M}+""")
    private val WHITESPACE_REGEX = Regex("""\s+""")
    private val STREET_PREFIX_START_REGEX = Regex(
        """^(via|viale|corso|piazza|piazzale|largo|strada|vicolo)\b\s*""",
        RegexOption.IGNORE_CASE
    )
    private val STREET_CLAUSE_REGEX = Regex(
        """\b(via|viale|corso|piazza|piazzale|largo|strada|vicolo)\s+(.+?)(?=\s+(?:passando\s+(?:da|per)|facendo\s+tappa|toccando|con\s+tappa|senza|evitando)\b|\s+(?:e|o|ma|poi)\s+(?=(?:via|viale|corso|piazza|piazzale|largo|strada|vicolo)\b)|\s*\|\s*|\s*[,;.!?]|\s*$)""",
        RegexOption.IGNORE_CASE
    )
    private val PREPOSITION_CITY_SPLIT_REGEX = Regex(
        """^(.+?)\s+(?:a|ad|di|in)\s+([\p{L}'’-]+(?:\s+[\p{L}'’-]+){0,3})$""",
        RegexOption.IGNORE_CASE
    )
    private val HOUSE_NUMBER_REGEX = Regex("""^\d+[a-zA-Z]?(?:/\d+[a-zA-Z]?)?$""")
    private val CITY_TOKEN_REGEX = Regex("""^[\p{L}'’-]+$""")
    private val WAYPOINT_TRIGGER_REGEX = Regex(
        """(?:passando\s+(?:da|per)|facendo\s+tappa\s+(?:a|ad|in)|toccando|con\s+tappa\s+(?:a|ad|in))\s+(?:a\s+|in\s+)?$""",
        RegexOption.IGNORE_CASE
    )
    private val NON_CITY_TRAILING_WORDS = setOf(
        "veloce", "subito", "oggi", "domani", "ora", "adesso", "presto",
        "autostrada", "curve", "tornanti", "sterrato", "moto", "piedi"
    )
    private val ITALIAN_LOWERCASE_PARTICLES = setOf(
        "di", "del", "dello", "della", "dei", "degli", "delle",
        "a", "ad", "al", "allo", "alla", "ai", "agli", "alle",
        "da", "dal", "dallo", "dalla", "dai", "dagli", "dalle",
        "in", "nel", "nello", "nella", "nei", "negli", "nelle",
        "su", "sul", "sullo", "sulla", "sui", "sugli", "sulle",
        "con", "per", "e", "o"
    )
    private val GROUNDING_WORD_REGEX = Regex("""\p{L}[\p{L}'’-]*""")
    private val GROUNDING_IGNORED_WORDS = setOf(
        "via", "viale", "corso", "piazza", "piazzale", "largo", "strada", "vicolo",
        "passo", "colle", "monte", "lago", "valle", "ponte",
        "della", "dello", "delle", "degli", "nella", "nello", "nelle", "negli",
        "sulla", "sullo", "sulle", "sugli", "dalla", "dallo", "dalle", "dagli",
        "alla", "allo", "alle", "agli", "verso", "senza", "passando", "facendo", "toccando"
    )

    private data class StreetAddress(
        val prefix: String,
        val street: String,
        val city: String,
        val formatted: String,
        val isWaypointContext: Boolean
    )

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

    fun parse(
        rawOutput: String,
        rawSttTranscript: String? = null
    ): Result<AiRouteIntent> = runCatching {
        val cleanedJson = extractJsonObject(rawOutput)
        val json = JSONObject(cleanedJson)

        val gemmaTranscript = extractOptionalString(json, "transcript", "spoken_text", "spokenText")
        val immutableRawStt = rawSttTranscript?.trim()?.takeIf { it.isNotEmpty() }
        val effectiveTranscript = immutableRawStt ?: gemmaTranscript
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

        val parsedIntent = AiRouteIntent(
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
            transcript = effectiveTranscript,
            rawSttTranscript = immutableRawStt,
            poiCategory = poiCategory,
            poiStopLocation = poiStopLocation,
            serviceAlongRoute = serviceAlongRoute,
            noAction = extractBoolean(json, "noAction", "no_action", default = false)
        )
        val addressRepaired = repairStreetAddresses(parsedIntent, immutableRawStt ?: gemmaTranscript)
        groundProperNamesWithTranscript(addressRepaired, immutableRawStt)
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
                rawSttTranscript = phrase,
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
                rawSttTranscript = phrase,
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
     * from unambiguous Italian patterns in [request], and conservatively repairs street addresses
     * degraded by Gemma (e.g. dropped prefix, missing city, or spurious `"Via <City>"` fragment).
     * Never overwrites `rawSttTranscript` or phonetically corrected toponyms without street prefixes.
     */
    internal fun repairExplicitService(intent: AiRouteIntent, request: String?): AiRouteIntent {
        val effectiveRequest = request?.trim()?.takeIf { it.isNotEmpty() }
            ?: intent.rawSttTranscript
            ?: intent.transcript
        val addressRepaired = repairStreetAddresses(intent, effectiveRequest)
        val fallback = fallbackFromRawRequest(request) ?: return addressRepaired
        val preservedDestination = addressRepaired.destination?.trim()?.takeIf { it.isNotEmpty() }
        val preservedCategory = addressRepaired.poiCategory?.trim()?.takeIf { it.isNotEmpty() }
        val preservedStop = addressRepaired.poiStopLocation?.trim()?.takeIf { it.isNotEmpty() }
        val preservedWaypoints = addressRepaired.waypoints.ifEmpty { fallback.waypoints }

        val finalDestination = preservedDestination ?: fallback.destination
        val finalCategory = preservedCategory ?: fallback.poiCategory
        val finalStop = preservedStop ?: fallback.poiStopLocation
        val recoveredAny = preservedDestination == null ||
            preservedCategory == null ||
            (fallback.poiStopLocation != null && preservedStop == null)

        if (!recoveredAny && addressRepaired.hasRouteTarget) {
            return addressRepaired
        }

        return addressRepaired.copy(
            destination = finalDestination,
            poiCategory = finalCategory,
            poiStopLocation = finalStop,
            isRoundTrip = if (preservedDestination == null) false else addressRepaired.isRoundTrip,
            serviceAlongRoute = addressRepaired.serviceAlongRoute ||
                (finalStop != null && (addressRepaired.isRoundTrip || !finalDestination.isNullOrBlank())),
            noAction = false,
            waypoints = preservedWaypoints
        )
    }

    /**
     * Realigns truncated or subword-mangled proper names in `destination` and `waypoints`
     * against the original [rawSttTranscript] (e.g. `"Cune"` -> `"Cuneo"`, `"Mondì"` -> `"Mondovì"`),
     * while preserving intentional STT phonetic corrections by Gemma (e.g. `"domo ossola"` -> `"Domodossola"`).
     */
    internal fun groundProperNamesWithTranscript(
        intent: AiRouteIntent,
        rawSttTranscript: String?
    ): AiRouteIntent {
        val transcript = rawSttTranscript?.trim()?.takeIf { it.isNotEmpty() } ?: return intent
        val transcriptWords = GROUNDING_WORD_REGEX.findAll(transcript).map { it.value }.toList()
        if (transcriptWords.isEmpty()) return intent

        val foldedTranscriptWords = transcriptWords.map(::foldForMatch)
        val transcriptFoldedSet = foldedTranscriptWords.toSet()

        fun realignField(value: String?): String? {
            val trimmed = value?.trim()?.takeIf { it.isNotEmpty() } ?: return value
            return GROUNDING_WORD_REGEX.replace(trimmed) { match ->
                realignTokenWithTranscript(
                    token = match.value,
                    transcriptWords = transcriptWords,
                    foldedTranscriptWords = foldedTranscriptWords,
                    transcriptFoldedSet = transcriptFoldedSet
                )
            }
        }

        val updatedDest = realignField(intent.destination)
        val updatedWaypoints = intent.waypoints.map { wp -> realignField(wp) ?: wp }
        return if (updatedDest == intent.destination && updatedWaypoints == intent.waypoints) {
            intent
        } else {
            intent.copy(destination = updatedDest, waypoints = updatedWaypoints)
        }
    }

    private fun realignTokenWithTranscript(
        token: String,
        transcriptWords: List<String>,
        foldedTranscriptWords: List<String>,
        transcriptFoldedSet: Set<String>
    ): String {
        if (token.length < 4) return token
        val foldedToken = foldForMatch(token)
        if (foldedToken.length < 4 || foldedToken in GROUNDING_IGNORED_WORDS) return token
        if (foldedToken in transcriptFoldedSet) return token

        // Guardrail: never undo Gemma's intentional join of split STT words (e.g. "domo ossola" -> "Domodossola").
        for (i in 0 until foldedTranscriptWords.lastIndex) {
            val left = foldedTranscriptWords[i]
            val right = foldedTranscriptWords[i + 1]
            if (left.length < 3 || right.length < 3) continue
            val joined = left + right
            val distJoined = levenshteinDistance(foldedToken, joined)
            if (distJoined <= 2 &&
                distJoined < levenshteinDistance(foldedToken, left) &&
                distJoined < levenshteinDistance(foldedToken, right)
            ) {
                return token
            }
        }

        val candidates = ArrayList<String>()
        for (i in transcriptWords.indices) {
            val candidate = transcriptWords[i]
            val foldedCandidate = foldedTranscriptWords[i]
            if (foldedCandidate.length < foldedToken.length) continue
            val isPrefixMatch = foldedCandidate.startsWith(foldedToken)
            val isCloseEditMatch = foldedCandidate.take(3) == foldedToken.take(3) &&
                levenshteinDistance(foldedToken, foldedCandidate) <= 2
            if (isPrefixMatch || isCloseEditMatch) {
                candidates.add(candidate)
            }
        }

        val distinctMatches = candidates.distinctBy(::foldForMatch)
        if (distinctMatches.size != 1) return token
        return preserveProperNameCapitalization(token, distinctMatches.first())
    }

    private fun preserveProperNameCapitalization(
        originalToken: String,
        transcriptWord: String
    ): String {
        if (transcriptWord.any { it.isUpperCase() }) return transcriptWord
        val firstChar = originalToken.firstOrNull() ?: return transcriptWord
        return if (firstChar.isUpperCase()) {
            transcriptWord.replaceFirstChar { ch ->
                if (ch.isLowerCase()) ch.titlecase(Locale.ITALIAN) else ch.toString()
            }
        } else {
            transcriptWord
        }
    }

    /**
     * Conservative anti-degradation check based on [request] (preferring immutable `rawSttTranscript`):
     * extracts explicit street addresses (`via/viale/corso/piazza/piazzale/largo/strada/vicolo` +
     * street + optional house number + town, with or without preposition `"a"`), restores full
     * `"<Prefix> <Street>, <City>"` entities when Gemma degraded them to a bare street, bare city,
     * prefix+street without city, or spurious `"Via <City>"` fragment, and removes duplicate/spurious
     * fragments. Guardrail: never touches fields when [request] has no explicit street prefixes.
     */
    internal fun repairStreetAddresses(intent: AiRouteIntent, request: String?): AiRouteIntent {
        val rawRequest = request?.trim()?.takeIf { it.isNotEmpty() } ?: return intent
        val addresses = extractExplicitStreetAddresses(rawRequest)
        if (addresses.isEmpty()) return intent

        val consumed = BooleanArray(addresses.size)
        val currentDest = intent.destination?.trim()?.takeIf { it.isNotEmpty() }
        var updatedDest = currentDest

        if (currentDest != null) {
            if (hasStreetPrefix(currentDest)) {
                val fullIdx = addresses.indexOfFirst { matchesFullAddress(currentDest, it) }
                if (fullIdx >= 0) {
                    consumed[fullIdx] = true
                } else if (!currentDest.contains(',')) {
                    val partialIdx = addresses.indexOfFirst {
                        !it.isWaypointContext && matchesPrefixStreetOnly(currentDest, it)
                    }
                    if (partialIdx >= 0) {
                        updatedDest = addresses[partialIdx].formatted
                        consumed[partialIdx] = true
                    }
                }
            } else {
                val idx = addresses.indexOfFirst {
                    !it.isWaypointContext && matchesAddressWithoutPrefix(currentDest, it)
                }
                if (idx >= 0) {
                    updatedDest = addresses[idx].formatted
                    consumed[idx] = true
                }
            }
        }

        val destCityFolded = updatedDest?.substringAfterLast(',', "")?.trim()
            ?.takeIf { it.isNotEmpty() && updatedDest.contains(',') }
            ?.let(::foldForMatch)
            ?: addresses.firstOrNull { !it.isWaypointContext && updatedDest != null && matchesFullAddress(updatedDest, it) }
                ?.let { foldForMatch(it.city) }

        val waypointFoldedSet = intent.waypoints.map { foldForMatch(stripStreetPrefix(it)) }.toSet()
        val updatedWaypoints = ArrayList<String>(intent.waypoints.size)

        for (wp in intent.waypoints) {
            val trimmedWp = wp.trim()
            if (trimmedWp.isEmpty()) continue

            if (hasStreetPrefix(trimmedWp)) {
                val fullIdx = addresses.indexOfFirst { matchesFullAddress(trimmedWp, it) }
                if (fullIdx >= 0) {
                    consumed[fullIdx] = true
                    addUniqueWaypoint(updatedWaypoints, trimmedWp, updatedDest)
                    continue
                }

                // Spurious "<Prefix> <City>" fragment (e.g. "Via Mondovì")
                val spuriousCityAddrIdx = findSpuriousPrefixCityMatch(trimmedWp, addresses)
                if (spuriousCityAddrIdx >= 0) {
                    val addr = addresses[spuriousCityAddrIdx]
                    val streetCoveredElsewhere = foldForMatch(addr.street) in waypointFoldedSet
                    if (!consumed[spuriousCityAddrIdx] && addr.isWaypointContext && !streetCoveredElsewhere) {
                        consumed[spuriousCityAddrIdx] = true
                        addUniqueWaypoint(updatedWaypoints, addr.formatted, updatedDest)
                    }
                    continue
                }

                // Prefix + street without city (e.g. "Via Ripa" -> "Via Ripe, Mondovì")
                if (!trimmedWp.contains(',')) {
                    val partialIdx = addresses.indices.firstOrNull { i ->
                        !consumed[i] && matchesPrefixStreetOnly(trimmedWp, addresses[i])
                    }
                    if (partialIdx != null) {
                        consumed[partialIdx] = true
                        addUniqueWaypoint(updatedWaypoints, addresses[partialIdx].formatted, updatedDest)
                        continue
                    }
                }

                addUniqueWaypoint(updatedWaypoints, trimmedWp, updatedDest)
                continue
            }

            val wpFolded = foldForMatch(trimmedWp)
            val streetMatchIdx = addresses.indices.firstOrNull { i ->
                !consumed[i] && foldForMatch(addresses[i].street) == wpFolded
            }
            if (streetMatchIdx != null) {
                consumed[streetMatchIdx] = true
                addUniqueWaypoint(updatedWaypoints, addresses[streetMatchIdx].formatted, updatedDest)
                continue
            }

            val unconsumedCityIdx = addresses.indices.firstOrNull { i ->
                !consumed[i] &&
                    addresses[i].isWaypointContext &&
                    matchesAddressWithoutPrefix(trimmedWp, addresses[i]) &&
                    foldForMatch(addresses[i].street) !in waypointFoldedSet
            }
            if (unconsumedCityIdx != null) {
                consumed[unconsumedCityIdx] = true
                addUniqueWaypoint(updatedWaypoints, addresses[unconsumedCityIdx].formatted, updatedDest)
                continue
            }

            val isDuplicateCityOfAddress = (destCityFolded != null && wpFolded == destCityFolded) ||
                addresses.indices.any { i -> consumed[i] && foldForMatch(addresses[i].city) == wpFolded }
            if (isDuplicateCityOfAddress) {
                continue
            }

            addUniqueWaypoint(updatedWaypoints, trimmedWp, updatedDest)
        }

        return if (updatedDest == intent.destination && updatedWaypoints == intent.waypoints) {
            intent
        } else {
            intent.copy(destination = updatedDest, waypoints = updatedWaypoints)
        }
    }

    private fun extractExplicitStreetAddresses(request: String): List<StreetAddress> {
        val result = ArrayList<StreetAddress>()
        for (match in STREET_CLAUSE_REGEX.findAll(request)) {
            val prefix = match.groupValues[1].trim()
            val clause = match.groupValues[2].trim()
            if (clause.isEmpty()) continue

            val (street, city) = parseStreetAndCityFromClause(clause) ?: continue
            val beforeStart = request.substring(0, match.range.first)
            val windowBefore = if (beforeStart.length > 40) {
                beforeStart.substring(beforeStart.length - 40)
            } else {
                beforeStart
            }
            val isWaypointContext = WAYPOINT_TRIGGER_REGEX.containsMatchIn(windowBefore)
            val formatted = "${formatAddressWords("$prefix $street")}, ${formatAddressWords(city)}"
            result.add(
                StreetAddress(
                    prefix = prefix,
                    street = street,
                    city = city,
                    formatted = formatted,
                    isWaypointContext = isWaypointContext
                )
            )
        }
        return result
    }

    private fun parseStreetAndCityFromClause(clause: String): Pair<String, String>? {
        PREPOSITION_CITY_SPLIT_REGEX.matchEntire(clause)?.let { prepMatch ->
            val street = prepMatch.groupValues[1].trim()
            val city = prepMatch.groupValues[2].trim()
            if (street.isNotEmpty() && city.isNotEmpty() &&
                foldForMatch(city) !in NON_CITY_TRAILING_WORDS
            ) {
                return street to city
            }
        }

        val tokens = clause.split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
        if (tokens.size < 2) return null

        val lastToken = tokens.last()
        if (!CITY_TOKEN_REGEX.matches(lastToken) ||
            foldForMatch(lastToken) in NON_CITY_TRAILING_WORDS
        ) {
            return null
        }

        val lastDigitIdx = tokens.indexOfLast { HOUSE_NUMBER_REGEX.matches(it) }
        if (lastDigitIdx in 0 until tokens.lastIndex) {
            val cityTokens = tokens.subList(lastDigitIdx + 1, tokens.size)
            if (cityTokens.all { CITY_TOKEN_REGEX.matches(it) }) {
                val street = tokens.subList(0, lastDigitIdx + 1).joinToString(" ")
                val city = cityTokens.joinToString(" ")
                return street to city
            }
        }

        val street = tokens.dropLast(1).joinToString(" ")
        return street to lastToken
    }

    private fun formatAddressWords(raw: String): String {
        val tokens = raw.trim().split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
        return tokens.mapIndexed { index, token ->
            val lower = token.lowercase(Locale.ITALIAN)
            when {
                token.any { it.isUpperCase() } -> token
                index > 0 && lower in ITALIAN_LOWERCASE_PARTICLES -> lower
                else -> lower.replaceFirstChar { ch ->
                    if (ch.isLowerCase()) ch.titlecase(Locale.ITALIAN) else ch.toString()
                }
            }
        }.joinToString(" ")
    }

    private fun foldForMatch(text: String): String =
        Normalizer.normalize(text.lowercase(Locale.ITALIAN), Normalizer.Form.NFKD)
            .replace(COMBINING_MARKS_REGEX, "")
            .replace(WHITESPACE_REGEX, " ")
            .trim()

    private fun hasStreetPrefix(value: String): Boolean =
        STREET_PREFIX_START_REGEX.containsMatchIn(value.trim())

    private fun stripStreetPrefix(value: String): String =
        value.trim().replaceFirst(STREET_PREFIX_START_REGEX, "").trim()

    private fun matchesAddressWithoutPrefix(value: String, addr: StreetAddress): Boolean {
        val foldedVal = foldForMatch(value)
        val foldedStreet = foldForMatch(addr.street)
        val foldedCity = foldForMatch(addr.city)
        return foldedVal == foldedStreet ||
            foldedVal == foldedCity ||
            foldedVal == "$foldedStreet, $foldedCity" ||
            foldedVal == "$foldedStreet $foldedCity"
    }

    private fun matchesFullAddress(value: String, addr: StreetAddress): Boolean {
        val foldedVal = foldForMatch(value)
        val foldedFormatted = foldForMatch(addr.formatted)
        return foldedVal == foldedFormatted ||
            (hasStreetPrefix(value) &&
                foldedVal.contains(foldForMatch(addr.street)) &&
                foldedVal.contains(foldForMatch(addr.city)))
    }

    private fun matchesPrefixStreetOnly(value: String, addr: StreetAddress): Boolean {
        if (!hasStreetPrefix(value)) return false
        val bodyFolded = foldForMatch(stripStreetPrefix(value))
        val streetFolded = foldForMatch(addr.street)
        if (bodyFolded == streetFolded) return true
        if (bodyFolded.length >= 3 && streetFolded.length >= 3 &&
            levenshteinDistance(bodyFolded, streetFolded) <= 2
        ) {
            return true
        }
        return false
    }

    private fun findSpuriousPrefixCityMatch(
        value: String,
        addresses: List<StreetAddress>
    ): Int {
        val bodyFolded = foldForMatch(stripStreetPrefix(value))
        if (bodyFolded.isEmpty()) return -1
        return addresses.indexOfFirst { addr ->
            bodyFolded == foldForMatch(addr.city) &&
                bodyFolded != foldForMatch(addr.street)
        }
    }

    private fun levenshteinDistance(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
            }
            curr.copyInto(prev)
        }
        return prev[b.length]
    }

    private fun addUniqueWaypoint(
        target: MutableList<String>,
        candidate: String,
        destination: String?
    ) {
        if (destination != null && candidate.equals(destination, ignoreCase = true)) {
            return
        }
        if (target.none { it.equals(candidate, ignoreCase = true) }) {
            target.add(candidate)
        }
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
