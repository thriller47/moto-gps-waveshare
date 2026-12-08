package com.motogps.android.jni

import androidx.annotation.Keep

/** Experimental headless projection. The existing BLE path is untouched. */
@Keep
object MotoRenderScene {
    init { System.loadLibrary("motogps_jni") }

    private external fun nativeProject(
        lat: Int, lon: Int, heading: Double, route: IntArray, roads: IntArray
    ): IntArray?

    private external fun nativeFullRoute(lat: Int, lon: Int, heading: Double, route: IntArray): FloatArray?

    fun packFullRoute(route: List<GeoPointE6>): IntArray = IntArray(route.size * 2).also { raw ->
        route.forEachIndexed { i, p -> raw[i*2] = p.latitudeE6; raw[i*2+1] = p.longitudeE6 }
    }

    fun projectFullRoute(origin: GeoPointE6, heading: Double, packed: IntArray): FloatArray? =
        nativeFullRoute(origin.latitudeE6, origin.longitudeE6, heading, packed)

    private external fun nativeMetricSegments(lat: Double, lon: Double, heading: Double,
                                              radius: Double, packed: IntArray): FloatArray?

    internal fun projectMetricSegments(lat: Double, lon: Double, heading: Double,
                                       radius: Double, packed: IntArray): FloatArray? =
        nativeMetricSegments(lat, lon, heading, radius, packed)

    data class Pixel(val x: Int, val y: Int)
    data class Road(val roadClass: Int, val points: List<Pixel>)
    data class Scene(val route: List<Pixel>, val roads: List<Road>)

    fun project(origin: GeoPointE6, heading: Double, route: List<GeoPointE6>,
                roads: List<MotoBLEMapRoadPolyline>): Scene? {
        require(route.size in 2..24 && roads.size <= 24)
        require(roads.sumOf { it.points.size } <= 192)
        val r = route.flatMap { listOf(it.latitudeE6, it.longitudeE6) }.toIntArray()
        val b = roads.flatMap { road ->
            listOf(road.roadClass, road.points.size) +
                road.points.flatMap { listOf(it.latitudeE6, it.longitudeE6) }
        }.toIntArray()
        val raw = nativeProject(origin.latitudeE6, origin.longitudeE6, heading, r, b)
            ?: return null
        var i = 2
        fun points(n: Int) = List(n) { Pixel(raw[i++], raw[i++]) }
        val projectedRoute = points(raw[0])
        val projectedRoads = List(raw[1]) {
            val cls = raw[i++]
            val count = raw[i++]
            Road(cls, points(count))
        }
        check(i == raw.size)
        return Scene(projectedRoute, projectedRoads)
    }
}
