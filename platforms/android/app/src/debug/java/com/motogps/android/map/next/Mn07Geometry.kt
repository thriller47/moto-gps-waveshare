package com.motogps.android.map.next

import kotlin.math.max
import kotlin.math.min

/** Exact, undirected canonical key. Same fields as the historical oracle;
 * known/replaces are membership metadata, not part of that oracle. */
internal data class MnSegmentKey(
    val way: Long, val a: MnPoint, val b: MnPoint,
    val cls: Int, val speed: Int, val layer: Int, val junction: Int
) {
    fun canonicalLine(): String =
        "$way,${a.x},${a.y},${a.id},${b.x},${b.y},${b.id},$cls,$speed,$layer,$junction"
}

private fun pointBeforeOrEqual(a: MnPoint, b: MnPoint): Boolean =
    if (a.x != b.x) a.x < b.x else if (a.y != b.y) a.y < b.y else a.id <= b.id

internal fun structuredKey(way: Long, a: MnPoint, b: MnPoint, attrs: MnAttrs): MnSegmentKey {
    val forward = pointBeforeOrEqual(a, b)
    return MnSegmentKey(way, if (forward) a else b, if (forward) b else a,
        attrs.cls, attrs.speed, attrs.layer, attrs.junction)
}

/** Same Liang–Barsky tests, in the same order and with the same Double arithmetic.
 * No per-segment arrays or captured mutable state. */
internal fun hitScalar(a: MnPoint, b: MnPoint, q: MnBox): Boolean {
    var lo = 0.0
    var hi = 1.0
    for (i in 0..3) {
        val p: Double
        val v: Double
        when (i) {
            0 -> { p = a.x.toDouble()-b.x; v = a.x.toDouble()-q.w }
            1 -> { p = b.x.toDouble()-a.x; v = q.e.toDouble()-a.x }
            2 -> { p = a.y.toDouble()-b.y; v = a.y.toDouble()-q.s }
            else -> { p = b.y.toDouble()-a.y; v = q.n.toDouble()-a.y }
        }
        if (p == 0.0) {
            if (v < 0) return false
        } else {
            val t = v/p
            if (p < 0) lo = max(lo,t) else hi = min(hi,t)
            if (lo > hi) return false
        }
    }
    return true
}

internal fun addStructuredSegments(out: MutableSet<MnSegmentKey>, way: Long,
                                   points: List<MnPoint>, attrs: MnAttrs, box: MnBox) {
    require(points.size in 2..150000)
    for (i in 0 until points.lastIndex) {
        val a = points[i]; val b = points[i+1]
        if (hitScalar(a,b,box)) {
            out.add(structuredKey(way,a,b,attrs))
            require(out.size <= 150000) { "MN06 merged segment cap" }
        }
    }
}

internal fun canonicalKeys(keys: Set<MnSegmentKey>): Set<String> =
    keys.mapTo(HashSet<String>(keys.size), MnSegmentKey::canonicalLine)
