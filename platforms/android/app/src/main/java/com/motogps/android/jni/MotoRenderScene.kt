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

    private external fun nativeCreateZoom(geometryAware: Boolean): Long
    private external fun nativeDestroyZoom(handle: Long)
    private external fun nativeZoomActive(handle: Long): Boolean
    private external fun nativeZoom(handle: Long, lat: Int, lon: Int, heading: Double,
        token: Long, generation: Long, maneuver: Int, distance: Double, speed: Double,
        active: Boolean, route: IntArray): Double
    private external fun nativePerspective(shortSide: Float, anchorY: Float,
        height: Float, percent: Int): FloatArray?

    internal fun perspective(shortSide: Float, anchorY: Float, height: Float, percent: Int) =
        nativePerspective(shortSide, anchorY, height, percent)

    private external fun nativeScreenSegments(segments: FloatArray, output: FloatArray,
        dx: Float, dy: Float, rotation: Float, ppm: Float, anchorX: Float, anchorY: Float,
        width: Float, height: Float, margin: Float, depth: Float, vertical: Float, behind: Float,
        firstOffset: Int, firstFraction: Float): Int

    internal fun screenSegments(segments: FloatArray, output: FloatArray,
        dx: Float, dy: Float, rotation: Float, ppm: Float, anchorX: Float, anchorY: Float,
        width: Float, height: Float, margin: Float, optics: FloatArray,
        firstOffset: Int = 0, firstFraction: Float = 0f): Int =
        nativeScreenSegments(segments,output,dx,dy,rotation,ppm,anchorX,anchorY,
            width,height,margin,optics[0],optics[1],optics[2],firstOffset,firstFraction)

    // Android map keeps its geometry-aware policy. The embedded stream opts
    // out to match the currently qualified ESP32 curve-zoom firmware.
    internal class ZoomSession(geometryAware: Boolean = true) : AutoCloseable {
        private var handle = nativeCreateZoom(geometryAware)
        val available: Boolean get() = handle != 0L
        val maneuverZoomActive: Boolean get() = available && nativeZoomActive(handle)
        fun update(snapshot: MotoBLENavigationSnapshot, origin: GeoPointE6,
                   route: List<GeoPointE6>): Double {
            if (handle == 0L) return 1.0
            val maneuver = when(snapshot.maneuverName) {
                "keep_left" -> 2
                "turn_left" -> 3
                "u_turn" -> 5
                "keep_right" -> 6
                "turn_right" -> 7
                "roundabout" -> 10
                "arrive" -> 12
                else -> 1
            }
            return nativeZoom(handle, origin.latitudeE6, origin.longitudeE6,
                snapshot.headingCentiDegrees / 100.0, snapshot.routeToken,
                snapshot.routeGeneration, maneuver, snapshot.distanceToManeuverM.toDouble(),
                snapshot.speedDeciKPH / 36.0,
                snapshot.stateName == "navigating" && snapshot.hasFix &&
                    !snapshot.gnssStale && !snapshot.offRoute,
                packFullRoute(route)).coerceIn(1.0,4.0)
        }
        override fun close() {
            if (handle != 0L) {
                nativeDestroyZoom(handle)
                handle = 0L
            }
        }
    }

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
