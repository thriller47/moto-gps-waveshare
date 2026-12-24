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
    private fun link(a: MnPoint,b: MnPoint)=
        structuredKey(42,a,b,MnAttrs(2,50,false,-1,0,false))

    @Test fun coincidentNodesRemainSeparateAndAuditable() {
        val a=MnPoint(0,0,10)
        val b=MnPoint(0,0,11)
        val cut=link(a,b)
        val visible=setOf(link(MnPoint(-1,0,9),a),link(b,MnPoint(1,0,12)))
        val raw=visible+cut
        val roads=mn09Roads(raw)
        check(roads.map { it.nodeIds.toSet() }.toSet()==setOf(setOf(9L,10L),setOf(11L,12L)))
        check(roads==mn09Roads(raw.reversed().toSet()))
        val drawn=mn08Legacy(roads,box)
        check(drawn.keys==visible && mn09RoundTrip(raw,drawn)==1)
        check(runCatching { mn09RoundTrip(raw,drawn.copy(keys=visible.drop(1).toSet())) }.isFailure)
        check(runCatching { mn09RoundTrip(raw,drawn.copy(keys=setOf(edge(4,5),cut))) }.isFailure)
        check(runCatching { mn09RoundTrip(raw,drawn.copy(invalid=1)) }.isFailure)
    }

    @Test fun zeroLengthBranchStillSplitsTheWay() {
        val center=MnPoint(2,0,2)
        val cut=link(center,center.copy(id=22))
        val raw=setOf(edge(1,2),edge(2,3),cut)
        check(mn09Roads(raw).size==2)
        val only=setOf(cut,link(center,center.copy(id=23)))
        check(mn09Roads(only).isEmpty())
        check(mn09RoundTrip(only,mn08Legacy(emptyList(),box))==2)
        for(bad in listOf(edge(1,1),cut.copy(b=cut.a.copy(x=8)),cut.copy(speed=0),
            cut.copy(layer=10),cut.copy(way=0))) {
            check(runCatching { mn09Roads(raw+bad) }.isFailure)
        }
    }

    @Test fun cutCyclePreservesBothEndIds() {
        val a=MnPoint(4,4,40)
        val b=a.copy(id=41)
        val u=MnPoint(0,0,1)
        val v=MnPoint(2,0,2)
        val raw=setOf(link(u,v),link(v,a),link(a,b),link(b,u))
        val roads=mn09Roads(raw)
        val ids=roads.single().nodeIds
        check(setOf(ids.first(),ids.last())==setOf(40L,41L))
        check(mn09RoundTrip(raw,mn08Legacy(roads,box))==1)
    }

    @Test fun rawV4KeepsTheLinkWhileDrawingOmitsIt() {
        val raw=(1..3594).mapTo(HashSet()) { edge(1,2,it.toLong()) }
        val link=link(MnPoint(2,0,2),MnPoint(2,0,100))
        raw.add(link)
        val roads=mn09Roads(raw)
        val drawn=mn08Legacy(roads,box)
        check(mn09RoundTrip(raw,drawn)==1 && drawn.keys.size==3594)
        val base=roads.single { it.osmWayId==42L }
        val v4=base.copy(points=base.points+base.points.last(),nodeIds=base.nodeIds+100L)
        check(mn08Legacy(roads+v4,box).keys==raw)
        check(mn08Legacy(roads+v4.copy(nodeIds=base.nodeIds+101L),box).keys!=raw)
    }

    @Test fun independentDirectChecksServeNextFromFirstRequest(){
        val g=Mn10Gate()
        repeat(30) { index ->
            val number=index+1
            val audit=number<=2 || number%10==0
            check(g.audit(0)==audit)
            check(g.decide(0,if(audit) true else null)=="next")
            check(g.audit(1))
        }
        check(g.decide(1,true)=="next")
        check(g.decide(1,false)=="cache_parity")
        check(g.blocked && g.decide(0,true)=="blocked")
    }
    @Test fun missingDirectCheckBlocksBothSources(){
        val g=Mn10Gate()
        check(g.decide(0,null)=="missing_audit")
        check(g.decide(1,true)=="blocked")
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
