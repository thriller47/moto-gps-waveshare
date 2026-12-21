package com.motogps.android.map.next

import com.motogps.android.jni.GeoPointE6
import com.motogps.android.map.MapRoadSegment

/** A way may enter the query several times. Join only through degree-two
 * vertices with identical OSM identity, coordinates and road attributes. */
private data class RoadId(val way: Long,val cls: Int,val speed: Int,val layer: Int,val junction: Int)

internal fun mn09Roads(keys: Set<MnSegmentKey>): List<MapRoadSegment> {
    require(keys.size<=MN07D_MAX_KEYS)
    val result=ArrayList<MapRoadSegment>()
    val groups=keys.sortedWith(compareBy<MnSegmentKey>({it.way},{it.cls},{it.layer},{it.speed},
        {it.junction},{it.a},{it.b})).groupBy { RoadId(it.way,it.cls,it.speed,it.layer,it.junction) }
    for((id,edges) in groups) {
        val incident=linkedMapOf<MnPoint,MutableList<Int>>()
        edges.forEachIndexed { index,k ->
            require(k.a.id!=k.b.id && (k.a.x!=k.b.x || k.a.y!=k.b.y))
            incident.getOrPut(k.a){ArrayList(2)}.add(index)
            incident.getOrPut(k.b){ArrayList(2)}.add(index)
        }
        val used=BooleanArray(edges.size)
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
        for((point,adj) in incident) if(adj.size!=2) for(index in adj) path(point,index)
        edges.forEachIndexed { index,k -> path(k.a,index) } // closed cycles
    }
    return result
}

/** Independent per-source qualification. Failed comparisons latch V4 for this process. */
internal class Mn09Gate {
    private val passes=IntArray(2)
    private val served=IntArray(2)
    @Volatile var blocked=false
        private set
    fun block() { blocked=true }
    fun audit(i:Int)=passes[i]<2 || (served[i]+1)%10==0
    fun decide(i:Int,exact:Boolean?):String {
        if(blocked) return "blocked"
        if(exact==false) { block(); return "mismatch" }
        if(audit(i) && exact!=true) return "missing_audit"
        served[i]++
        if(passes[i]<2) { passes[i]++;return "qualification" }
        return "next"
    }
}
