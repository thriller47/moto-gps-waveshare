package com.motogps.android.viewmodel

import com.motogps.android.jni.GeoPointE6
import com.motogps.android.jni.MotoBLENavigationSnapshot
import com.motogps.android.map.MapRoadSegment

/** Immutable local frame input, not a BLE payload. */
data class LocalRenderFrame(
    val snapshot: MotoBLENavigationSnapshot,
    val origin: GeoPointE6,
    val fullRoute: List<GeoPointE6>,
    val roads: List<MapRoadSegment>,
    val speedAlertDistanceM: Int? = null,
    val zoomWindow: List<GeoPointE6> = emptyList()
)
