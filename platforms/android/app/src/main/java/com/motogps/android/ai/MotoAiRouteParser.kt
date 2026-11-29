package com.motogps.android.ai

import org.json.JSONObject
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
    val transcript: String? = null
)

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
            transcript = transcript
        )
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
