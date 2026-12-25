package com.motogps.android.viewmodel

internal data class StopLimits(val km: Int, val minutes: Int, val radius: Int) {
    init { require(km in 1..50 && minutes in 1..60 && radius in 1..20) }

    fun applyTo(request: SmartStopRequest, explicit: List<String>): SmartStopRequest =
        request.copy(maxExtraMinutes = if ("minutes" in explicit) request.maxExtraMinutes else minutes,
            maxExtraKm = if ("km" in explicit) request.maxExtraKm else km,
            fixedMinutes = "minutes" in explicit, fixedKm = "km" in explicit, radiusKm = radius)

    companion object {
        fun defaults(kind: SmartStopKind) = when(kind) {
            SmartStopKind.COFFEE, SmartStopKind.FUEL -> StopLimits(5,10,5)
            SmartStopKind.FOOD, SmartStopKind.VIEWPOINT -> StopLimits(10,15,8)
            SmartStopKind.HOTEL, SmartStopKind.CASTLE, SmartStopKind.MUSEUM,
            SmartStopKind.MONUMENT, SmartStopKind.RUINS, SmartStopKind.ARCHAEOLOGY,
            SmartStopKind.ATTRACTION, SmartStopKind.CULTURE -> StopLimits(20,30,15)
            else -> StopLimits(25,40,15)
        }
    }
}

internal fun SmartStopRequest.wider(): SmartStopRequest = copy(
    maxExtraMinutes = if (fixedMinutes) maxExtraMinutes else (maxExtraMinutes+10).coerceAtMost(60),
    maxExtraKm = if (fixedKm) maxExtraKm else (maxExtraKm+5).coerceAtMost(50),
    radiusKm = if (anchor != null) radiusKm else (radiusKm+5).coerceAtMost(20)
)

internal fun SmartStopRequest.allowsRevision(next: SmartStopRequest) =
    next == copy(maxExtraMinutes = if (fixedMinutes) maxExtraMinutes else next.maxExtraMinutes,
        maxExtraKm = if (fixedKm) maxExtraKm else next.maxExtraKm,
        radiusKm = if (anchor == null) next.radiusKm else radiusKm) &&
        next.maxExtraMinutes in 1..60 && next.maxExtraKm in 1..50 && next.radiusKm in 1..20

