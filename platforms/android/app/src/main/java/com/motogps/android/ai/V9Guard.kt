package com.motogps.android.ai

import java.text.Normalizer
import java.util.Locale

/** Experimental preflight only. PREVIEW never authorizes a navigation mutation. */
internal data class V9Slot(val role: String, val start: Int, val end: Int, val text: String)
internal data class V9Input(val text: String, val intent: String, val slots: List<V9Slot>, val preferences: Set<String>)
internal data class V9RouteState(val editable: Boolean, val pending: List<String> = emptyList(), val completed: Int = 0,
                                val destination: String? = null)
internal enum class V9Disposition { NO_ACTION, CLARIFY, PREVIEW }
internal data class V9Decision(val disposition: V9Disposition, val reason: String,
                               val preferences: Set<String> = emptySet(), val pendingIndex: Int? = null,
                               val quantities: Map<String, Int> = emptyMap())

internal object V9Guard {
    private val stops = setOf("STOP_COFFEE", "STOP_FUEL", "STOP_FOOD", "STOP_VIEWPOINT")
    private val edits = setOf("ADD_PLACE", "REPLACE_DESTINATION", "REMOVE_STOP", "REMOVE_NEXT", "MOVE_UP", "MOVE_DOWN")
    private val routes = setOf("NEW_ROUTE", "ROUND_TRIP", "NEARBY_SERVICE")
    private val stopRoles = setOf("STOP_TIME", "STOP_DISTANCE", "STOP_HALF", "STOP_SOON", "MAX_EXTRA_TIME", "MAX_EXTRA_DISTANCE")
    private fun fold(s: String) = Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim().replace(Regex(" +"), " ")
    private val ones = listOf("", "uno", "due", "tre", "quattro", "cinque", "sei", "sette", "otto", "nove")
    private val teens = listOf("dieci", "undici", "dodici", "tredici", "quattordici", "quindici", "sedici", "diciassette", "diciotto", "diciannove")
    private val tens = listOf("", "", "venti", "trenta", "quaranta", "cinquanta", "sessanta", "settanta", "ottanta", "novanta")
    private val numbers = buildMap {
        put("un", 1); put("una", 1)
        for (n in 1..999) {
            val rest = n % 100; val h = n / 100
            val prefix = if (h == 0) "" else (if (h == 1) "" else ones[h]) + "cento"
            val suffix = when {
                rest < 10 -> ones[rest]
                rest < 20 -> teens[rest - 10]
                else -> (if (rest % 10 in listOf(1, 8)) tens[rest / 10].dropLast(1) else tens[rest / 10]) + ones[rest % 10]
            }
            put((if (h > 0 && rest in 80..89) prefix.dropLast(1) else prefix) + suffix, n)
        }
    }
    private val ordinals = listOf("prima", "seconda", "terza", "quarta", "quinta", "sesta", "settima", "ottava", "nona", "decima")
    private fun number(s: String) = s.toIntOrNull() ?: numbers[s]
    private fun ordinal(s: String): Int? = (number(s) ?: (ordinals.indexOf(s) + 1)).takeIf { it in 1..32 }
    private val distance = Regex("^(\\d+|[\\p{L}]+) (?:km|chilometr[oi]|kilometr[oi])$")
    private fun km(s: String) = distance.matchEntire(s)?.groupValues?.get(1)?.let(::number)
    private fun minutes(s: String): Int? {
        if (s in setOf("mezz ora", "mezza ora")) return 30
        if (s in setOf("un quarto d ora", "un quarto di ora")) return 15
        val m = Regex("^(\\d+|[\\p{L}]+) (minut[oi]|or[ae])(?: e (mezza|\\d+|[\\p{L}]+)(?: minuti?)?)?$").matchEntire(s) ?: return null
        val n = number(m.groupValues[1]) ?: return null
        val hours = m.groupValues[2] in setOf("ora", "ore")
        val rest = m.groupValues[3]
        if (!hours && rest.isNotEmpty()) return null
        val extra = if (rest.isEmpty()) 0 else if (rest == "mezza") 30 else number(rest) ?: return null
        if (extra !in 0..59) return null
        return (n.toLong() * (if (hours) 60 else 1) + extra).takeIf { it in 1..1440 }?.toInt()
    }
    private fun clarify(reason: String) = V9Decision(V9Disposition.CLARIFY, reason)

    /** UTF-16 offsets from Kotlin tokenizer; external code-point offsets must be converted first. */
    fun check(p: V9Input, state: V9RouteState): V9Decision {
        if (p.intent == "NO_ACTION") return V9Decision(V9Disposition.NO_ACTION, "no_action")
        if (p.intent == "REJECT") return clarify("model_reject")
        if (p.intent !in routes + stops + edits || p.text.isBlank()) return clarify("unknown_command")
        var end = 0
        for (s in p.slots) {
            if (s.start < end || s.end <= s.start || s.end > p.text.length ||
                p.text.substring(s.start, s.end) != s.text || s.text.isBlank()) return clarify("invalid_offsets")
            end = s.end
        }
        val by = p.slots.groupBy { it.role }
        fun n(role: String) = by[role]?.size ?: 0
        fun value(role: String) = by[role]?.singleOrNull()?.text
        fun only(vararg roles: String) = by.keys.all { it in roles }
        val context = p.intent in stops + edits
        if (context && !state.editable) return clarify("no_editable_route")
        if (context && state.completed !in 0..32) return clarify("invalid_route_state")
        val quantities = mutableMapOf<String, Int>()
        var index: Int? = null
        val prefs = if (context) emptySet() else p.preferences
        if (context && Regex("\\d[.,]\\d|[-−+]\\s*\\d").containsMatchIn(p.text)) return clarify("unsupported_quantity")
        when (p.intent) {
            "ADD_PLACE" -> if (!only("WAYPOINT") || n("WAYPOINT") != 1) return clarify("waypoint_required")
            "REPLACE_DESTINATION" -> {
                if (!only("DESTINATION", "PREVIOUS_PLACE") || n("DESTINATION") != 1 || n("PREVIOUS_PLACE") > 1) return clarify("destination_required")
                value("PREVIOUS_PLACE")?.let { if (state.destination == null || fold(it) != fold(state.destination)) return clarify("previous_destination_mismatch") }
            }
            "REMOVE_NEXT" -> {
                if (by.isNotEmpty() || state.pending.isEmpty()) return clarify("next_stop_unavailable")
                index = 0
            }
            "REMOVE_STOP", "MOVE_UP", "MOVE_DOWN" -> {
                if (p.slots.size != 1 || !only("STOP_NUMBER", "STOP_NAME") || (p.intent != "REMOVE_STOP" && n("STOP_NUMBER") != 1)) return clarify("stop_selector_required")
                index = if (n("STOP_NUMBER") == 1) {
                    val number = ordinal(fold(value("STOP_NUMBER")!!)) ?: return clarify("invalid_stop_number")
                    number - state.completed - 1
                } else {
                    val name = fold(value("STOP_NAME")!!)
                    state.pending.indices.filter { fold(state.pending[it]) == name }.singleOrNull() ?: return clarify("stop_name_not_unique")
                }
                if (index !in state.pending.indices) return clarify("stop_unavailable")
                if ((p.intent == "MOVE_UP" && index == 0) || (p.intent == "MOVE_DOWN" && index == state.pending.lastIndex)) return clarify("move_out_of_bounds")
            }
            in stops -> {
                if (!by.keys.all { it in stopRoles } || by.values.any { it.size != 1 } || by.keys.count { it.startsWith("STOP_") } > 1) return clarify("incompatible_stop_slots")
                for ((role, limit) in mapOf("STOP_TIME" to 600, "STOP_DISTANCE" to 500, "MAX_EXTRA_TIME" to 60, "MAX_EXTRA_DISTANCE" to 50)) {
                    val raw = value(role) ?: continue
                    val amount = (if (role.endsWith("TIME")) minutes(fold(raw)) else km(fold(raw))) ?: return clarify("invalid_quantity")
                    if (amount !in 1..limit) return clarify("quantity_out_of_range")
                    quantities[role] = amount
                }
                // No quantity inferred from omitted/malformed spans. The planner still validates budgets and actual route.
            }
            in routes -> {
                if (p.intent == "NEARBY_SERVICE") {
                    if (by.isNotEmpty() || prefs.count { it.startsWith("POI_") } != 1 || "SERVICE_ALONG_ROUTE" in prefs) return clarify("nearby_service_incompatible")
                } else {
                    if (!only("DESTINATION", "WAYPOINT", "STOP_LOCATION", "DURATION", "REJECTED_LOCATION") ||
                        n("DESTINATION") != (if (p.intent == "NEW_ROUTE") 1 else 0) || n("WAYPOINT") > 8 || n("STOP_LOCATION") > 1 || n("DURATION") > 1) return clarify("route_slots_incompatible")
                    val rejected = by["REJECTED_LOCATION"].orEmpty().map { fold(it.text) }.toSet()
                    if (p.slots.any { it.role in setOf("DESTINATION", "WAYPOINT", "STOP_LOCATION") && fold(it.text) in rejected }) return clarify("conflicting_places")
                }
                if (prefs.count { it.startsWith("CURVY_") } > 1 || prefs.count { it.startsWith("POI_") } > 1) return clarify("conflicting_preferences")
                if ("MIDPOINT" in prefs && "SERVICE_ALONG_ROUTE" !in prefs || "SERVICE_ALONG_ROUTE" in prefs && prefs.none { it.startsWith("POI_") }) return clarify("service_preferences_incompatible")
                if ("HIGHWAY_THRESHOLD" in prefs && (p.intent != "NEW_ROUTE" || "AVOID_HIGHWAYS" !in prefs || n("DURATION") != 1)) return clarify("highway_threshold_incompatible")
            }
        }
        // Preview is intentionally not an execution token: show proposed action and revalidate live state at confirmation.
        return V9Decision(V9Disposition.PREVIEW, if (p.intent in edits || p.intent in stops || state.editable && p.intent != "NEARBY_SERVICE") "confirm_route_change" else "preview_only", prefs, index, quantities)
    }
}
