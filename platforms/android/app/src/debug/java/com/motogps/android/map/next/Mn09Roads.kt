package com.motogps.android.map.next

import com.motogps.android.jni.GeoPointE6
import com.motogps.android.map.MapRoadSegment

/** A way may enter the query several times. Join only through degree-two
 * vertices with identical OSM identity, coordinates and road attributes. */
private data class RoadId(val way: Long,val cls: Int,val speed: Int,val layer: Int,val junction: Int)

internal fun MnSegmentKey.samePosition() = a.x == b.x && a.y == b.y

/** Only zero-length links may disappear in the drawable round trip.
 * Direct and V4 audits still compare the complete input, including those links. */
internal fun mn09RoundTrip(raw: Set<MnSegmentKey>, drawn: Mn08Legacy): Int {
    check(drawn.invalid == 0 && drawn.unidentified == 0)
    val omitted = raw.size - drawn.keys.size
    if (omitted == 0) {
        check(drawn.keys == raw)
    } else {
        check(omitted > 0 && raw.count { it.samePosition() } == omitted)
        check(drawn.keys.all { !it.samePosition() && it in raw })
    }
    return omitted
}

internal fun mn09Roads(keys: Set<MnSegmentKey>): List<MapRoadSegment> {
    require(keys.size<=MN07D_MAX_KEYS)
    val result=ArrayList<MapRoadSegment>()
    val groups=keys.sortedWith(compareBy<MnSegmentKey>({it.way},{it.cls},{it.layer},{it.speed},
        {it.junction},{it.a},{it.b})).groupBy { RoadId(it.way,it.cls,it.speed,it.layer,it.junction) }
    for((id,edges) in groups) {
        val incident=linkedMapOf<MnPoint,MutableList<Int>>()
        val used=BooleanArray(edges.size)
        edges.forEachIndexed { index,k ->
            require(k.a.id!=k.b.id)
            if (k.samePosition()) {
                // Keep both identities in the incidence map. This edge contributes
                // to degree but cannot be traversed or emitted as a polyline.
                require(k.way>0 && k.cls in 0..3 && k.speed in 5..140 &&
                    k.layer in -9..9 && k.junction in 0..2)
                used[index]=true
            }
            incident.getOrPut(k.a){ArrayList(2)}.add(index)
            incident.getOrPut(k.b){ArrayList(2)}.add(index)
        }
        fun path(start: MnPoint,first: Int) {
            if(used[first]) return
            val pts=ArrayList<MnPoint>()
            var p=start
            var i=first
            pts.add(p)
            while(!used[i]) {
                used[i]=true
                val k=edges[i]
                p=if(p==k.a) k.b else k.a
                pts.add(p)
                val adj=incident.getValue(p)
                if(adj.size!=2) break
                i=if(adj[0]==i) adj[1] else adj[0]
            }
            result.add(MapRoadSegment(id.cls,id.speed,pts.minOf{it.y},pts.minOf{it.x},
                pts.maxOf{it.y},pts.maxOf{it.x},pts.map{GeoPointE6(it.y,it.x)},
                id.way,id.layer,pts.map{it.id},id.junction))
        }
        for((point,adj) in incident) {
            // A ring cut by an omitted link has two ends, even at degree two.
            if(adj.size!=2 || adj.any { edges[it].samePosition() })
                for(index in adj) path(point,index)
        }
        edges.forEachIndexed { index,k -> path(k.a,index) } // closed cycles
    }
    return result
}

/** First two and every tenth completed, nonempty validated request per source get a direct native check.
 * No qualification phase. A mismatch or reader failure latches both sources off. */
internal class Mn10Gate {
    private val served = IntArray(2) // completed validated reads (including late completion)
    @Volatile var blocked = false
        private set
    fun block() { blocked = true }
    fun audit(i: Int) = served[i] < 2 || (served[i] + 1) % 10 == 0
    fun decide(i: Int, direct: Boolean?): String {
        if (blocked) return "blocked"
        if (direct == false || (audit(i) && direct != true)) {
            block()
            return if (direct == false) "cache_parity" else "missing_audit"
        }
        served[i]++
        return "next"
    }
}
