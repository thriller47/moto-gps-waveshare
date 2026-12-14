package com.motogps.android.viewmodel

import com.motogps.android.jni.GeoPointE6

/** Complete last committed route, independent of the planning options and camera. */
data class ActiveRouteOverview(
    val routeToken: Long,
    val routeGeneration: Long,
    val points: List<GeoPointE6>,
    val pending: List<PlaceSearchResult>,
    val completedCount: Int,
    val destination: PlaceSearchResult,
    val totalDistanceM: Long
)
