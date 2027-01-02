package com.motogps.android.viewmodel

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** The explicit voice-service lookup has the same category semantics as the
 * local index; no free-text or unconstrained 150 km fallback. Preserve local
 * behavior when the index is available (including a genuine empty result). */
internal object ServicePoiCategoryFallback {
    suspend fun resolve(
        centerLat: Double,
        centerLon: Double,
        radiiKm: List<Double>,
        limit: Int,
        local: () -> OfflinePoiCategorySearch.ExactCategoryQueryResult,
        online: suspend (Double) -> List<PlaceSearchResult>
    ): OfflinePoiCategorySearch.ExactCategoryQueryResult {
        require(radiiKm.isNotEmpty() && radiiKm.size <= 3 &&
            radiiKm.all { it in 1.0..30.0 } && limit in 1..8)
        require(centerLat.isFinite() && centerLat in -85.0..85.0 &&
            centerLon.isFinite() && centerLon in -180.0..180.0)
        currentCoroutineContext().ensureActive()
        val localResult = local()
        currentCoroutineContext().ensureActive()
        if (localResult.indexAvailable) return localResult
        var lastRadius = 0.0
        for (radius in radiiKm) {
            currentCoroutineContext().ensureActive()
            lastRadius = radius
            val candidates = try {
                online(radius)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                return localResult.copy(radiusKmUsed = radius, candidates = emptyList(),
                    onlineStatus = OfflinePoiCategorySearch.OnlineStatus.UNAVAILABLE)
            }
            currentCoroutineContext().ensureActive()
            val selected = OfflinePoiCategorySearch.dedupeAndSelectExactPois(
                candidates, centerLat, centerLon, radius, limit).map {
                it.copy(searchSource = "Photon online")
            }
            if (selected.isNotEmpty()) return localResult.copy(
                radiusKmUsed = radius, candidates = selected,
                onlineStatus = OfflinePoiCategorySearch.OnlineStatus.OK)
        }
        return localResult.copy(radiusKmUsed = lastRadius, candidates = emptyList(),
            onlineStatus = OfflinePoiCategorySearch.OnlineStatus.OK)
    }
}
