package com.motogps.android.viewmodel

import com.motogps.android.jni.GeoPointE6
import com.motogps.android.map.MapRoadSegment

/** Same closest-segment threshold as before, but an empty/unknown result is
 * an explicit 0, not a carry-over from the preceding map query. */
internal object RoadSpeedLimit {
    fun select(roads: List<MapRoadSegment>, distance: (GeoPointE6, GeoPointE6) -> Double): Int {
        var minimum = Double.POSITIVE_INFINITY
        var limit = 0
        for (road in roads) {
            if (road.roadClass !in 0..3 || road.points.size < 2) continue
            for (i in 0 until road.points.lastIndex) {
                val d = distance(road.points[i], road.points[i + 1])
                if (d.isFinite() && d >= 0.0 && d < minimum) {
                    minimum = d
                    limit = road.maxSpeedKph
                }
            }
        }
        return if (minimum <= 50.0) limit.coerceAtLeast(0) else 0
    }
}
