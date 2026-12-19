package com.motogps.android.ai

import com.motogps.android.viewmodel.PlaceSearchResult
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
        .replace(Regex(""",\s*(?=(?:e )?(?:fermandoci|fermiamoci|con (?:una )?sosta|facendo (?:una )?sosta) )"""), " ")
        .replace(Regex("""[\s\p{Z}]+"""), " ").trim()

    fun stop(spec: C7AndroidBridge.StopSpec): SmartStopRequest {
        // Named-centre constraints are not implemented by the existing timed
        // planner. Do not silently convert them into a halfway or nearby stop.
        require(spec.location == null && spec.timing != "location") {
            "Sosta C7 in una località non ancora disponibile; usa le tappe manuali."
        }
        val kind = when (spec.category) {
            "coffee", "bar" -> SmartStopKind.COFFEE
            "food" -> SmartStopKind.FOOD
            "fuel" -> SmartStopKind.FUEL
            "viewpoint" -> SmartStopKind.VIEWPOINT
            else -> throw IllegalArgumentException("Categoria sosta non supportata dal pianificatore")
        }
        val timing = when (spec.timing) {
            "soon" -> SmartStopWhen.SOON
            "half" -> SmartStopWhen.HALF
            "time" -> SmartStopWhen.TIME
            "distance" -> SmartStopWhen.DISTANCE
            else -> throw IllegalArgumentException("Posizione sosta non supportata")
        }
        return SmartStopRequest(kind,timing,spec.value,
            if ("minutes" in spec.explicitBudget) spec.maxExtraMinutes else 5,
            if ("km" in spec.explicitBudget) spec.maxExtraKm else 2)
            .also { it.validate() }
    }

    fun contextual(proposal: C7AndroidBridge.Proposal): ContextualRouteCommand = when (proposal) {
        is C7AndroidBridge.Proposal.EditStop -> ContextualRouteCommand.FindStop(stop(proposal.request))
        is C7AndroidBridge.Proposal.EditPlace -> ContextualRouteCommand.FindPlace(proposal.query,proposal.replaceDestination)
        else -> throw IllegalArgumentException("Comando C7 non valido per la modifica dell'itinerario")
    }

    fun satisfied(required: SmartStopRequest?, stops: List<PlaceSearchResult>): Boolean =
        required == null || stops.any { it.smartStopRequest == required }
}
