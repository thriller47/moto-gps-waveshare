package com.motogps.android.map.next

import kotlin.random.Random
import org.junit.Test

class Mn08DirectionalTest {
    @Test fun straightThenReverse() {
        val plan=Mn08GeometryPlan()
        val a=MnMotionCache({ MnMotionLoad(emptySet()) },adaptive=true)
        val b=MnMotionCache({ MnMotionLoad(emptySet()) },adaptive=true,directional=true)
        var readsA=0
        var readsB=0
        for(i in (0..100)+(100 downTo 0)) {
            val q=MnBox(i*500,i*350,i*500+10000,i*350+10000)
            val centered=a.query(q)
            check(plan.wouldHit(q)==(centered.mode=="hit"))
            val result=b.query(q)
            val area=checkNotNull(result.coverage)
            check(containsBox(area,q) && area.e-area.w==15000 && area.n-area.s==13600)
            readsA+=centered.loads
            readsB+=result.loads
        }
        check(readsB<readsA)
    }

    @Test fun exactOnTurnsZoomAndJumps() {
        val rng=Random(808)
        val world=(1..1200).map {
            val x=rng.nextInt(-50000,50001)
            val y=rng.nextInt(-50000,50001)
            MnSegmentKey(it.toLong(),MnPoint(x,y,1),MnPoint(x+3000,y+1700,2),1,50,0,0)
        }
        fun direct(q: MnBox)=world.filterTo(HashSet()){hitScalar(it.a,it.b,q)}
        val cache=MnMotionCache({ MnMotionLoad(direct(it)) },adaptive=true,directional=true)
        val seq=motionSteps(MnBox(-5000,-5000,5000,5000)).map { it.box }
        var x=0
        var y=0
        val walk=List(500) {
            x=(x+rng.nextInt(-3000,3001)).coerceIn(-40000,40000)
            y=(y+rng.nextInt(-3000,3001)).coerceIn(-40000,40000)
            MnBox(x,y,x+10000,y+10000)
        }
        for(q in seq+walk) check(cache.query(q).keys==direct(q))
    }

    @Test fun boundariesCapAndFailure() {
        val q=MnBox(0,0,10000,10000)
        var fail=false
        val c=MnMotionCache({ check(!fail); MnMotionLoad(emptySet()) },adaptive=true,directional=true)
        check(c.query(q).mode=="initial")
        fail=true
        check(runCatching { c.query(MnBox(3000,2000,13000,12000)) }.isFailure)
        check(c.query(q).mode=="hit")
        fail=false
        check(c.query(MnBox(179990000,0,179999999,10000)).mode=="bypass_bounds")
        val edge=MnBox(179984900,0,179999900,13600)
        check(mn08Target(edge,edge.copy(w=edge.w-4000,e=edge.e-4000))==edge)
        val keys=(1L..2L).map { MnSegmentKey(it,MnPoint(0,0,1),MnPoint(1,1,2),1,50,0,0) }.toSet()
        val small=MnMotionCache({ MnMotionLoad(keys) },maxKeys=1,adaptive=true,directional=true)
        val r=small.query(q)
        check(r.mode=="bypass_cap" && r.coverage==null && r.keys==keys)
    }
}
