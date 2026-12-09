package com.motogps.android.viewmodel

import com.motogps.android.jni.GeoPointE6
import com.motogps.android.jni.MotoBLENavigationSnapshot
import com.motogps.android.map.MapRoadSegment

/** Accepted travel-course timestamp in the Android elapsed-realtime clock. */
data class RenderCourseFix(val elapsedMs: Long, val headingDeg: Double)

enum class LocalMarkerKind { WAYPOINT, ARRIVAL, CAMERA_CONTEXT, CAMERA_ACTIVE }
data class LocalMapMarker(val point: GeoPointE6,val kind: LocalMarkerKind,
                          val label: String = "")

/** Immutable local frame input, not a BLE payload. */
data class LocalRenderFrame(
    val snapshot: MotoBLENavigationSnapshot,
    val origin: GeoPointE6,
    val fullRoute: List<GeoPointE6>,
    val roads: List<MapRoadSegment>,
    val speedAlertDistanceM: Int? = null,
    val zoomWindow: List<GeoPointE6> = emptyList(),
    val courseFix: RenderCourseFix? = null,
    val positionFixElapsedMs: Long = 0L,
    val matchedShapeProgressM: Double? = null,
    val markers: List<LocalMapMarker> = emptyList()
)
