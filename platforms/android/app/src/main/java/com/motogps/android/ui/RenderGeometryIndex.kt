package com.motogps.android.ui

import com.motogps.android.jni.GeoPointE6
import kotlin.math.*

/** Immutable 64-edge blocks. Adjacent blocks share their boundary vertex.
 * A bounding box covers complete segments, including long crossings with
 * both endpoints outside the view. Build once per route or local road scene. */
internal class RenderGeometryIndex private constructor(private val blocks: List<Block>) {
    private data class Block(val packed: IntArray,
        val minLat: Int, val maxLat: Int, val minLon: Int, val maxLon: Int,
        val chainage: DoubleArray)

    /** Only geographic candidate selection stays here. C++ owns projection
     * and clipping. One packed JNI call per road class/route, no native handles. */
    fun candidates(pose: RenderCameraPose, radiusM: Double, fromProgressM: Double = 0.0): IntArray {
        val northScale = Math.PI * 6371000.0 / 180.0
        val eastScale = northScale * cos(Math.toRadians(pose.lat)).coerceAtLeast(0.000001)
        val latDelta = radiusM / northScale * 1e6 * sqrt(2.0)
        val lonDelta = radiusM / eastScale * 1e6 * sqrt(2.0)
        val lat = pose.lat * 1e6
        val lon = pose.lon * 1e6
        val start=if(fromProgressM.isFinite()) fromProgressM.coerceAtLeast(0.0)
            else Double.POSITIVE_INFINITY
        val chosen = blocks.asSequence().filter { block ->
            block.chainage.last()>start &&
                block.maxLat >= lat-latDelta && block.minLat <= lat+latDelta &&
                block.maxLon >= lon-lonDelta && block.minLon <= lon+lonDelta
        }.map { block ->
            if(start<=block.chainage.first()) block.packed
            else {
                // A route has ordered chainage even if it loops back onto
                // the same road. Keep future legs, not just points ahead of
                // the screen anchor. Cut the first partially travelled edge.
                val i=block.chainage.indexOfFirst { it>start }
                val t=((start-block.chainage[i-1])/
                    (block.chainage[i]-block.chainage[i-1])).coerceIn(0.0,1.0)
                val count=block.chainage.size-i+1
                IntArray(1+count*2).also { out ->
                    out[0]=count
                    for(axis in 0..1) {
                        val a=block.packed[1+2*(i-1)+axis]
                        val b=block.packed[1+2*i+axis]
                        out[1+axis]=(a+(b-a)*t).roundToInt()
                    }
                    block.packed.copyInto(out,3,1+2*i)
                }
            }
        }.toList()
        val result = IntArray(chosen.sumOf { it.size })
        var offset = 0
        for (packed in chosen) {
            packed.copyInto(result, offset)
            offset += packed.size
        }
        return result
    }

    companion object {
        fun build(lines: Iterable<List<GeoPointE6>>): RenderGeometryIndex {
            val blocks = ArrayList<Block>()
            for (points in lines) {
                // Same units and formula as RouteProgressMatcher; this
                // chainage is per polyline (roads use the default zero).
                val cumulative=DoubleArray(points.size)
                for(i in 1 until points.size) {
                    val a=points[i-1]; val b=points[i]
                    cumulative[i]=cumulative[i-1]+hypot(
                        (b.latitudeE6-a.latitudeE6)/1e6*111195.0,
                        (b.longitudeE6-a.longitudeE6)/1e6*111195.0*
                            cos(Math.toRadians((a.latitudeE6+b.latitudeE6)/2e6)))
                }
                var first = 0
                while (first < points.lastIndex) {
                    val last = minOf(first+64, points.lastIndex)
                    var minLat = Int.MAX_VALUE
                    var maxLat = Int.MIN_VALUE
                    var minLon = Int.MAX_VALUE
                    var maxLon = Int.MIN_VALUE
                    val count = last-first+1
                    val packed = IntArray(1+count*2)
                    packed[0] = count
                    for (i in first..last) {
                        val p = points[i]
                        packed[1+2*(i-first)] = p.latitudeE6
                        packed[2+2*(i-first)] = p.longitudeE6
                        minLat = minOf(minLat,p.latitudeE6)
                        maxLat = maxOf(maxLat,p.latitudeE6)
                        minLon = minOf(minLon,p.longitudeE6)
                        maxLon = maxOf(maxLon,p.longitudeE6)
                    }
                    blocks.add(Block(packed,minLat,maxLat,minLon,maxLon,
                        cumulative.copyOfRange(first,last+1)))
                    first = last
                }
            }
            return RenderGeometryIndex(blocks)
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
