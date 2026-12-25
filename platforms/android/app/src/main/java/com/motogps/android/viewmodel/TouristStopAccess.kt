package com.motogps.android.viewmodel

/** Returns only reviewable candidates. SmartStopBudget still checks Valhalla's snap and detour. */
internal object TouristStopAccess {
    fun resolve(kind: SmartStopKind, poi: RoadDnaPoi, reference: List<Pair<Double,Double>>): PlaceSearchResult? {
        if (poi.category !in kind.tourist || poi.name.isBlank()) return null
        val point = poi.latitude to poi.longitude
        if (!SmartStopRoute.valid(point)) return null
        val area = poi.approximateArea || !poi.exactLocation
        if (!area && poi.category !in setOf("lago","spiaggia")) {
            return PlaceSearchResult(poi.name, poi.category, "Road DNA", poi.latitude, poi.longitude)
        }
        // Never navigate to an area centroid or a marker in water.
        val candidate = if (area) {
            RoadDnaAreaAccess.candidate(poi, reference)
        } else {
            val nearest = reference.minByOrNull { SmartStopRoute.metres(it, point) } ?: return null
            val distance = SmartStopRoute.metres(nearest, point)
            if (distance > 350.0) return null
            RoadDnaAreaAccess.pointCandidate(nearest, distance)
        } ?: return null
        return RoadDnaAreaAccess.roadPlace(poi.name, candidate)
    }
}
