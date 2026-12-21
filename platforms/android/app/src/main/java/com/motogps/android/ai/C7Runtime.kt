package com.motogps.android.ai

import com.motogps.android.viewmodel.PlaceSearchResult
import com.motogps.android.viewmodel.StopAnchor
import com.motogps.android.viewmodel.SmartStopKind
import com.motogps.android.viewmodel.SmartStopRequest
import com.motogps.android.viewmodel.SmartStopWhen

/** Bound to the reviewed intent, including the exact bare-name resolution. */
data class C7RouteContext(
    val intent: AiRouteIntent,
    val requiredStop: SmartStopRequest? = null,
    val bareTarget: PlaceSearchResult? = null,
    val explicitPreferences: Set<String> = emptySet()
)

internal object C7Runtime {
    // Normalize only harmless layout and apostrophes between letters. Keep
    // numeric punctuation/signs and compound delimiters for fail-closed parsing.
    fun normalizedInput(text: String): String = text.lowercase(java.util.Locale.ROOT)
        .replace(Regex("""(?<=\p{L})['’](?=\p{L})"""), " ")
        // Comma only at a recognised stop-clause boundary; preserve decimal
        // commas and all unrelated punctuation for fail-closed parsing.
        .replace(Regex(""",\s*(?=(?:e )?(?:fermandoci|fermiamoci|(?:con|facendo|facciamo) (?:una )?(?:sosta|pausa)) )"""), " ")
        .replace(Regex("""[\s\p{Z}]+"""), " ").trim()

    private fun stopKind(category: String) = when (category) {
        "coffee", "bar" -> SmartStopKind.COFFEE
        "food" -> SmartStopKind.FOOD
        "fuel" -> SmartStopKind.FUEL
        "viewpoint" -> SmartStopKind.VIEWPOINT
        else -> throw IllegalArgumentException("Categoria sosta non supportata dal pianificatore")
    }

    // STT only chooses text. The normal route pipeline must resolve a named
    // centre in Photon before creating the request or showing a preview.
    fun supportedStopSyntax(spec: C7AndroidBridge.StopSpec): Boolean = try {
        if (spec.timing == "location") {
            stopKind(spec.category)
            !spec.location.isNullOrBlank() && spec.value == 0 && spec.explicitBudget.isEmpty()
        } else {
            stop(spec)
            true
        }
    } catch (_: IllegalArgumentException) {
        false
    }

    fun stop(spec: C7AndroidBridge.StopSpec, resolve: (String) -> PlaceSearchResult? = { null }): SmartStopRequest {
        require((spec.location != null) == (spec.timing == "location"))
        val anchor = spec.location?.let { name ->
            val match = requireNotNull(resolve(name)) { "Località della sosta non univoca nell’indice offline" }
            StopAnchor(name, match.latitude, match.longitude)
        }
        val kind = stopKind(spec.category)
        val timing = when (spec.timing) {
            "location" -> SmartStopWhen.LOCATION
            "soon" -> SmartStopWhen.SOON
            "half" -> SmartStopWhen.HALF
            "time" -> SmartStopWhen.TIME
            "distance" -> SmartStopWhen.DISTANCE
            else -> throw IllegalArgumentException("Posizione sosta non supportata")
        }
        return SmartStopRequest(kind,timing,spec.value,
            if ("minutes" in spec.explicitBudget) spec.maxExtraMinutes else 5,
            if ("km" in spec.explicitBudget) spec.maxExtraKm else 2, anchor)
            .also { it.validate() }
    }

    // A standalone "via" between two place names may also introduce a street.
    // The preview must show both names. Never split numbered street addresses.
    fun routeProposal(
        text: String,
        exact: (String) -> PlaceSearchResult?,
        streetConflict: (String,String) -> Boolean
    ): C7AndroidBridge.Proposal {
        val normalized = normalizedInput(text)
        val primary = C7AndroidBridge.proposal(normalized, false)
        val intent = when (primary) {
            is C7AndroidBridge.Proposal.Route -> primary.intent
            is C7AndroidBridge.Proposal.RouteWithStop -> primary.baseIntent
            else -> return primary
        }
        // A mixed route may already have ordinary waypoints before the stop list.
        if (primary is C7AndroidBridge.Proposal.Route && intent.waypoints.isNotEmpty()) {
            stopMarker.find(normalized)?.let { marker ->
                val tail = normalized.substring(marker.range.last + 1)
                val count = 1 + stopJoin.findAll(tail).count()
                if (count > intent.waypoints.size || intent.waypoints.takeLast(count).any { exact(it) == null })
                    return C7AndroidBridge.Proposal.Clarify("stop_locality_ambiguous")
            }
        }
        val q = intent.destination ?: return primary
        if (" via " !in q || intent.poiCategory != null || q.any(Char::isDigit) ||
            q.startsWith("via ") || " in via " in q) return primary
        val parts = q.split(" via ")
        if (parts.size != 2 || intent.waypoints.isNotEmpty() || parts[0] == parts[1] ||
            streetConflict(parts[0],parts[1]) || parts.any { exact(it) == null })
            return C7AndroidBridge.Proposal.Clarify("via_ambiguous")
        val split = C7AndroidBridge.proposal(normalized.replaceFirst(q,parts.joinToString(" passando da ")),false)
        return if (split is C7AndroidBridge.Proposal.Route || split is C7AndroidBridge.Proposal.RouteWithStop)
            split else C7AndroidBridge.Proposal.Clarify("via_ambiguous")
    }

    private val stopMarker = Regex(C7Grammar.STOP_MARK)
    private val stopJoin = Regex(C7Grammar.PLAIN_JOIN)
    private const val item = """(?:tappa|sosta|fermata)"""
    private const val ordinal = """(?:prima|seconda|terza|quarta|quinta|sesta|settima|ottava|nona|decima)"""
    private const val direction = """(?:in alto|in basso|(?:pi[uù] )?(?:su|giu|giù))"""
    private val movePattern = Regex("""sposta(?:mi)? (?:($direction) )?(?:la )?(?:($ordinal) $item|$item (?:numero )?([0-9]+))(?: ($direction))?""")
    private val removePattern = Regex("""(?:togli|rimuovi|elimina) (?:la )?(?:($ordinal) $item|$item (?:numero )?([0-9]+)|$item (?:a|ad|in|di) ([\p{L} ]+))""")
    private val nextPattern = Regex("""(?:salta|saltiamo|togli|rimuovi) (?:la )?prossima tappa(?: del percorso)?""")

    // Only the explicit editor can supply these commands. Reuse ContextualNlu's
    // number limits and selection rules after a full match, never a partial edit.
    fun edit(text: String): ContextualRouteCommand {
        val s = normalizedInput(text)
        require(s.length in 1..500)
        if (nextPattern.matches(s)) return ContextualRouteCommand.Remove(ContextualRouteCommand.StopSelector.Next)
        movePattern.matchEntire(s)?.let {
            val (before,ord,num,after) = it.destructured
            require(before.isEmpty() != after.isEmpty()) { "Indica una sola direzione" }
            val movement = before+after
            // A standalone su/giù is supported only with a displayed index.
            require(ord.isEmpty() || movement.contains(' ')) { "Specifica la direzione dello spostamento" }
            val dir = if (movement.endsWith("su") || movement=="in alto") "su" else "giu"
            val cmd = ContextualNlu.parse("sposta tappa $ord$num $dir")
            require(cmd is ContextualRouteCommand.Move)
            return cmd
        }
        removePattern.matchEntire(s)?.let {
            val (ord,num,name) = it.destructured
            val selector = if (name.isEmpty()) ord+num else "a $name"
            val cmd = ContextualNlu.parse("rimuovi tappa $selector")
            require(cmd is ContextualRouteCommand.Remove)
            if (name.isNotEmpty()) {
                require(cmd.selector is ContextualRouteCommand.StopSelector.Name)
                require(!Regex(C7Grammar.CONJ).containsMatchIn(name))
            } else require(cmd.selector is ContextualRouteCommand.StopSelector.Number)
            return cmd
        }
        return contextual(C7AndroidBridge.proposal(s,true))
    }

    fun contextual(proposal: C7AndroidBridge.Proposal): ContextualRouteCommand = when (proposal) {
        is C7AndroidBridge.Proposal.EditStop -> ContextualRouteCommand.FindStop(stop(proposal.request))
        is C7AndroidBridge.Proposal.EditPlace -> ContextualRouteCommand.FindPlace(proposal.query,proposal.replaceDestination)
        else -> throw IllegalArgumentException("Comando C7 non valido per la modifica dell'itinerario")
    }

    fun satisfied(required: SmartStopRequest?, stops: List<PlaceSearchResult>): Boolean =
        required == null || stops.any { it.smartStopRequest == required }
}
