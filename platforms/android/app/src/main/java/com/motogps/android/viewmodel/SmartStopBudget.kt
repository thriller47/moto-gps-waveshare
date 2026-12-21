package com.motogps.android.viewmodel

import kotlin.math.abs
import kotlin.math.max

/** Shared search/commit gate. Deltas are marginal versus the same itinerary
 * via the requested town for named stops, otherwise without this stop. */
internal object SmartStopBudget {
    fun centreReached(route: SmartStopRoute, index: Int, centre: StopAnchor): Boolean {
        if (index !in 0 until route.legs.lastIndex) return false
        val snap = route.points[route.legs[index].endIndex]
        return SmartStopRoute.metres(centre.point,snap) <= 500.0
    }

    fun evaluate(
        request: SmartStopRequest,
        baseline: SmartStopRoute,
        proposed: SmartStopRoute,
        insertAt: Int,
        place: PlaceSearchResult
    ): SmartStopCandidate? {
        request.validate()
        val anchor = request.anchor
        if (anchor != null && !centreReached(baseline,insertAt,anchor)) return null
        val addedLegs = if (anchor == null) 1 else 0
        if (proposed.legs.size != baseline.legs.size + addedLegs ||
            insertAt !in 0 until proposed.legs.lastIndex) return null
        val snap = proposed.points[proposed.legs[insertAt].endIndex]
        val maxSnap = if (request.kind == SmartStopKind.VIEWPOINT) 100.0 else 300.0
        if (SmartStopRoute.metres(snap, place.latitude to place.longitude) > maxSnap) return null
        val extraM = proposed.distanceM - baseline.distanceM
        val extraS = proposed.seconds - baseline.seconds
        if (extraM > request.maxExtraKm * 1000L || extraS > request.maxExtraMinutes * 60L) return null
        val arrivalM = proposed.legs.take(insertAt + 1).sumOf { it.distanceM }
        val arrivalS = proposed.legs.take(insertAt + 1).sumOf { it.seconds }
        val desired = when (request.timing) {
            SmartStopWhen.LOCATION -> {
                val centre = requireNotNull(request.anchor)
                if (!centre.contains(place.latitude to place.longitude) || !centre.contains(snap)) return null
                return SmartStopCandidate(place, insertAt, arrivalM, arrivalS, extraM, extraS, proposed.points)
            }
            SmartStopWhen.SOON -> 0.0
            SmartStopWhen.TIME -> request.value * 60.0
            SmartStopWhen.DISTANCE -> request.value * 1000.0
            SmartStopWhen.HALF -> baseline.distanceM / 2.0
        }
        val total = if (request.timing == SmartStopWhen.TIME) baseline.seconds.toDouble()
            else baseline.distanceM.toDouble()
        val tolerance = if (request.timing == SmartStopWhen.TIME) max(600.0, desired * 0.25)
            else max(8000.0, desired * 0.25)
        val arrival = if (request.timing == SmartStopWhen.TIME) arrivalS.toDouble() else arrivalM.toDouble()
        if (request.timing == SmartStopWhen.SOON) {
            if (arrivalM > 30_000L + request.maxExtraKm * 1000L) return null
        } else if (desired >= total || abs(arrival - desired) > tolerance) return null
        return SmartStopCandidate(place, insertAt, arrivalM, arrivalS, extraM, extraS, proposed.points)
    }

    /** Recheck each selected stop against its fresh reference route.
     * Return only the exact proposed route that passed all checks. */
    fun <T> verified(
        pending: List<PlaceSearchResult>,
        calculate: (List<PlaceSearchResult>) -> T,
        read: (T, Int) -> SmartStopRoute,
        onValidated: (SmartStopCandidate, SmartStopRequest) -> Unit = { _, _ -> }
    ): T {
        pending.forEach { it.smartStopRequest?.validate() }
        val proposal = calculate(pending)
        val proposed = read(proposal, pending.size + 1)
        pending.forEachIndexed { index, place ->
            val request = place.smartStopRequest ?: return@forEachIndexed
            val reference = request.anchor?.let { centre ->
                pending.toMutableList().apply { set(index,centre.waypoint()) }
            } ?: pending.filterIndexed { i, _ -> i != index }
            val baseline = read(calculate(reference), reference.size + 1)
            val accepted = requireNotNull(evaluate(request, baseline, proposed, index, place)) {
                "La sosta ${place.name} non rispetta più tempo, distanza o accesso richiesti. Rimuovila e ripeti la ricerca."
            }
            onValidated(accepted, request)
        }
        return proposal
    }
}
