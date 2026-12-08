package com.motogps.android.viewmodel

import com.motogps.android.jni.GeoPointE6
import com.motogps.android.jni.MotoBLEMapRoadPolyline
import com.motogps.android.jni.MotoBLENavigationSnapshot

/** Immutable local frame input, not a BLE payload. */
data class LocalRenderFrame(
    val snapshot: MotoBLENavigationSnapshot,
    val origin: GeoPointE6,
    val route: List<GeoPointE6>,
    val roads: List<MotoBLEMapRoadPolyline>,
    val speedAlertDistanceM: Int? = null,
    val fullRoute: List<GeoPointE6> = route
)
