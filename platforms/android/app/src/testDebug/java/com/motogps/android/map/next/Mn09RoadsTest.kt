package com.motogps.android.map.next

import org.junit.Test

class Mn09RoadsTest {
    private val box=MnBox(-100,-100,100,100)
    private fun edge(a:Int,b:Int,way:Long=42L,ring:Int=0):MnSegmentKey {
        fun point(i:Int)=MnPoint(i%10,i/10,i.toLong())
        return structuredKey(way,point(a),point(b),MnAttrs(2,50,false,-1,ring,false))
    }
    @Test fun fragmentsAndLayer(){
        val k=setOf(edge(3,2),edge(1,2),edge(5,6),edge(3,4).copy(layer=1),edge(4,5,43))
        val r=mn09Roads(k)
        check(r.size==4 && r.any{it.nodeIds==listOf(1L,2L,3L)})
        check(mn08Legacy(r,box).keys==k)
        check(mn09Roads(k.reversed().toSet())==r)
    }
    @Test fun ringAndExits(){
        val k=setOf(edge(1,2,7,1),edge(2,12,7,1),edge(12,11,7,1),edge(11,1,7,1),
            edge(12,13,9),edge(2,3,8))
        val r=mn09Roads(k)
        val ring=r.single{it.junctionKind==1}
        check(ring.nodeIds.first()==ring.nodeIds.last() && ring.points.size==5)
        check(ring.minLatE6==0 && ring.maxLatE6==1 && ring.minLonE6==1 && ring.maxLonE6==2)
        check(mn08Legacy(r,box).keys==k)
    }
    @Test fun branchesDoNotInventConnections(){
        val k=setOf(edge(1,2),edge(2,3),edge(2,12))
        check(mn09Roads(k).size==3 && mn08Legacy(mn09Roads(k),box).keys==k)
        check(runCatching{mn09Roads(setOf(edge(1,1)))}.isFailure)
        check(mn09Roads(emptySet()).isEmpty())
    }
    @Test fun gatesIndependentAndMismatchLatches(){
        val g=Mn09Gate()
        check(g.decide(0,null)=="missing_audit")
        repeat(2){check(g.audit(0) && g.decide(0,true)=="qualification")}
        check(g.audit(1))
        repeat(7){check(!g.audit(0) && g.decide(0,null)=="next")}
        check(g.audit(0) && g.decide(0,true)=="next")
        check(g.decide(1,false)=="mismatch")
        check(g.blocked && g.decide(0,true)=="blocked")
    }
    @Test fun taggedRoundaboutKeepsFourExits(){
        val k=HashSet<MnSegmentKey>()
        val ring=(0..15).map { j ->
            val t=j*Math.PI/8
            MnPoint(7000000+(220*Math.cos(t)).toInt(),44000000+(160*Math.sin(t)).toInt(),j+1L)
        }
        for((i,p) in ring.withIndex()){
            k.add(structuredKey(90,p,ring[(i+1)%16],MnAttrs(2,40,false,0,1,false)))
            if(i%4==0) k.add(structuredKey(100L+i,p,MnPoint(7000000+5*(p.x-7000000),
                44000000+5*(p.y-44000000),200L+i),MnAttrs(2,50,false,0,0,false)))
        }
        val roads=mn09Roads(k)
        val a=com.motogps.android.map.RoadContextJunctions.analyze(roads,44.0,7.0,null)
        check(a.focus?.exits?.size==4) { a.toString() }
    }
}
