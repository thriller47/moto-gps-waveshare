package com.motogps.android.map.next

import org.junit.Test

class Mn08SharedTest {
    private val world=(1..101).map {
        val x=(it-51)*500
        MnSegmentKey(it.toLong(),MnPoint(x,-10000,1),MnPoint(x,10000,2),1,50,0,0)
    }
    private fun direct(q: MnBox)=world.filterTo(HashSet()){hitScalar(it.a,it.b,q)}
    private val big=MnBox(-15000,-12000,15000,12000)
    private val small=MnBox(-1000,-1000,1000,1000)

    @Test fun readOnlyAndLocalFirst() {
        var calls=0
        fun cache()=MnMotionCache({ calls++; MnMotionLoad(direct(it),100) },adaptive=true,directional=true)
        val a=cache()
        val b=cache()
        check(a.tryHit(small)==null && calls==0)
        check(b.queryWithFallback(small,a).mode=="initial")
        val old=a.query(big)
        check(b.queryWithFallback(small,a).mode=="hit")
        val q=MnBox(9000,-500,10000,500)
        val r=b.queryWithFallback(q,a)
        check(r.mode=="shared_hit" && r.keys==direct(q) && r.coverage==old.coverage)
        check(r.loads==0 && r.wireBytes==0L && r.nativeMs==0.0 && r.parseMs==0.0)
        check(a.query(big).keys==direct(big) && b.query(small).mode=="hit" && calls==2)
        val outside=MnBox(17000,0,18000,1000)
        check(a.tryHit(outside)==null && calls==2)
        check(b.queryWithFallback(outside,a).keys==direct(outside) && calls==3)
        check(a.query(big).mode=="hit")
    }

    @Test fun capResetsSharingAndAggregatesBothLoads() {
        val c=MnMotionCache({ MnMotionLoad(direct(it),10,1.0,2.0,3.0,4.0,5.0,6.0) },maxKeys=2)
        val r=c.query(big)
        check(r.mode=="bypass_cap" && r.loads==2 && c.tryHit(small)==null)
        check(r.parseMs==6.0 && r.graphMergeMs==8.0 && r.replacementSqlOtherMs==10.0 &&
            r.replacementGeometryMs==12.0 && r.nativeMs==2.0 && r.membershipMs==4.0)
    }

    @Test fun movingBoxesMatchIndependentFullScan() {
        val a=MnMotionCache({ MnMotionLoad(direct(it)) },adaptive=true,directional=true)
        val b=MnMotionCache({ MnMotionLoad(direct(it)) },adaptive=true,directional=true)
        var shared=0
        for((i,step) in motionSteps(big).withIndex()){
            if(i%3==0) a.query(step.box)
            val x=(step.box.w+step.box.e)/2
            val y=(step.box.s+step.box.n)/2
            val q=MnBox(x-5000,y-5000,x+5000,y+5000)
            val r=b.queryWithFallback(q,a)
            if(r.mode=="shared_hit") shared++
            check(r.keys==direct(q))
        }
        check(shared>0)
    }
}
