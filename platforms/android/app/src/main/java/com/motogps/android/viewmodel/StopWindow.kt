package com.motogps.android.viewmodel

import kotlin.math.*

/** Envelopes only discover candidates. The planner clips to the actual route afterwards. */
internal data class StopWindow(val south: Double, val north: Double, val west: Double, val east: Double) {
    fun args() = arrayOf(south.toString(),north.toString(),west.toString(),east.toString())
}

internal fun SmartStopRoute.stopWindows(lo: Double, hi: Double, radiusKm: Int): List<StopWindow> {
    require(lo <= hi && radiusKm in 1..20)
    val result = mutableListOf<StopWindow>()
    val count = max(1, ceil((hi-lo)/25000.0).toInt())
    var index = 0
    var a = pointAt(lo)
    for (i in 1..count) {
        val end = lo+(hi-lo)*i/count
        val b = pointAt(end)
        var south = min(a.first,b.first)
        var north = max(a.first,b.first)
        var west = min(a.second,b.second)
        var east = max(a.second,b.second)
        while (index < points.size && chainage[index] <= end) {
            if (chainage[index] >= lo) {
                val p = points[index]
                south=min(south,p.first); north=max(north,p.first)
                west=min(west,p.second); east=max(east,p.second)
            }
            index++
        }
        // Include the existing 350 m roadside-access tolerance for tourist areas.
        val dy = (radiusKm*1000.0 + 350.0)/111195.0
        val dx = dy / cos(Math.toRadians(max(abs(south),abs(north))+dy)).coerceAtLeast(0.02)
        result.add(StopWindow(south-dy,north+dy,west-dx,east+dx))
        a = b
    }
    return result
}
