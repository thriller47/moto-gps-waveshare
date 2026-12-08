package com.motogps.android.ui

import com.motogps.android.jni.GeoPointE6
import kotlin.math.*

/** Immutable 64-edge blocks. Adjacent blocks share their boundary vertex.
 * A bounding box covers complete segments, including long crossings with
 * both endpoints outside the view. Build once per route or local road scene. */
internal class RenderGeometryIndex private constructor(private val blocks: List<Block>) {
    private data class Block(val points: List<GeoPointE6>, val first: Int, val last: Int,
        val minLat: Int, val maxLat: Int, val minLon: Int, val maxLon: Int)

    fun visit(pose: RenderCameraPose, radiusM: Double,
              emit: (Float, Float, Float, Float) -> Unit) {
        val northScale = Math.PI * 6371000.0 / 180.0
        val eastScale = northScale * cos(Math.toRadians(pose.lat)).coerceAtLeast(0.000001)
        // The supported MotoMap regions do not cross the antimeridian.
        val latDelta = radiusM / northScale * 1e6
        val lonDelta = radiusM / eastScale * 1e6
        val lat = pose.lat * 1e6
        val lon = pose.lon * 1e6
        val angle = Math.toRadians(pose.heading)
        val sine = sin(angle)
        val cosine = cos(angle)
        // The index prefilter uses a circle enclosing the rotated square.
        val reach = sqrt(2.0)
        for (block in blocks) {
            if (block.maxLat < lat-latDelta*reach || block.minLat > lat+latDelta*reach ||
                block.maxLon < lon-lonDelta*reach || block.minLon > lon+lonDelta*reach) continue
            var ax = 0.0
            var ay = 0.0
            for (i in block.first..block.last) {
                val p = block.points[i]
                val east = (p.longitudeE6-lon) / 1e6 * eastScale
                val north = (p.latitudeE6-lat) / 1e6 * northScale
                val x = east*cosine-north*sine
                val y = -east*sine-north*cosine
                if (i != block.first) clipSegment(ax, ay, x, y, radiusM, emit)
                ax = x
                ay = y
            }
        }
    }

    companion object {
        fun build(lines: Iterable<List<GeoPointE6>>): RenderGeometryIndex {
            val blocks = ArrayList<Block>()
            for (points in lines) {
                var first = 0
                while (first < points.lastIndex) {
                    val last = minOf(first+64, points.lastIndex)
                    var minLat = Int.MAX_VALUE
                    var maxLat = Int.MIN_VALUE
                    var minLon = Int.MAX_VALUE
                    var maxLon = Int.MIN_VALUE
                    for (i in first..last) {
                        val p = points[i]
                        minLat = minOf(minLat,p.latitudeE6)
                        maxLat = maxOf(maxLat,p.latitudeE6)
                        minLon = minOf(minLon,p.longitudeE6)
                        maxLon = maxOf(maxLon,p.longitudeE6)
                    }
                    blocks.add(Block(points,first,last,minLat,maxLat,minLon,maxLon))
                    first = last
                }
            }
            return RenderGeometryIndex(blocks)
        }

        // Clip the actual segment, not its vertices; never join separated roads.
        internal fun clipSegment(ax: Double, ay: Double, bx: Double, by: Double,
                                 r: Double, emit: (Float, Float, Float, Float) -> Unit) {
            val dx = bx-ax
            val dy = by-ay
            var t0 = 0.0
            var t1 = 1.0
            fun edge(p: Double, q: Double): Boolean {
                if (p == 0.0) return q >= 0.0
                val t = q/p
                if (p < 0.0) t0 = maxOf(t0,t) else t1 = minOf(t1,t)
                return t0 <= t1
            }
            if (edge(-dx,ax+r) && edge(dx,r-ax) &&
                edge(-dy,ay+r) && edge(dy,r-ay)) {
                emit((ax+t0*dx).toFloat(),(ay+t0*dy).toFloat(),
                    (ax+t1*dx).toFloat(),(ay+t1*dy).toFloat())
            }
        }
    }
}

/** At 1x retain roughly 820 metres across the shorter viewport dimension.
 * No canonical display pixels are used by the live renderer. */
internal data class RenderViewport(val width: Int, val height: Int, val fullScreen: Boolean) {
    val shortSide = minOf(width,height).coerceAtLeast(1).toFloat()
    val pixelsPerMetre = shortSide / 820f
    val anchorX = width * 0.5f
    val anchorY = height * if (!fullScreen) 0.545f else if (width > height) 0.65f else 0.72f
    // Include a guard band for D1 camera motion, then clip to the actual Canvas.
    val queryRadiusM: Double get() = hypot(
        maxOf(anchorX,width-anchorX).toDouble(),
        maxOf(anchorY,height-anchorY).toDouble()) / pixelsPerMetre + 80.0
}
