package com.motogps.android.map.next

import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class Mn07AdaptiveCacheTest {
    private val attr=MnAttrs(3,50,false,0,0,false)
    private fun key(id: Long,x: Int,y: Int,u: Int,v: Int)=
        structuredKey(id,MnPoint(x,y,id),MnPoint(u,v,id+1),attr)
    private fun direct(all: Set<MnSegmentKey>,box: MnBox)=
        all.filterTo(HashSet()) { hitScalar(it.a,it.b,box) }

    @Test fun oneStripStaysIncrementalAndMultipleRebuild() {
        val all=setOf(key(1,-10000,0,10000,0),key(3,0,-10000,0,10000),
            key(5,2500,1800,2500,1800),key(7,2500,1801,2501,1800))
        val queries=ArrayList<MnBox>()
        val cache=MnMotionCache({q->queries.add(q);MnMotionLoad(direct(all,q),100)},adaptive=true)
        fun checkQuery(b: MnBox,mode: String,loads: Int) {
            queries.clear()
            val r=cache.query(b)
            assertEquals(mode,r.mode);assertEquals(loads,r.loads)
            assertEquals(loads,queries.size);assertEquals(loads*100L,r.wireBytes)
            assertEquals(direct(all,b),r.keys)
            if(mode=="adaptive_refill") {
                val c=checkNotNull(r.coverage)
                assertEquals(MnBox(c.w-1,c.s-1,c.e+1,c.n+1),queries.single())
            }
        }
        checkQuery(MnBox(-1000,-1000,1000,1000),"initial",1)
        checkQuery(MnBox(10,10,1010,1010),"hit",0)
        checkQuery(MnBox(2000,-1000,4000,1000),"incremental",1)
        checkQuery(MnBox(5000,3000,7000,5000),"adaptive_refill",1)
        checkQuery(MnBox(-5000,-5000,15000,15000),"adaptive_refill",1)
        checkQuery(MnBox(30000,30000,32000,32000),"jump",1)
    }

    @Test fun exactTriplesAcrossMotionAndZoom() {
        val rng=Random(7081)
        val all=HashSet<MnSegmentKey>()
        repeat(3000){i->all.add(key(i.toLong()+1,rng.nextInt(-60000,60001),rng.nextInt(-60000,60001),
            rng.nextInt(-60000,60001),rng.nextInt(-60000,60001)))}
        all.add(key(4001,-100000,0,100000,0));all.add(key(4002,0,-100000,0,100000))
        all.add(key(4003,2500,1800,2500,1800));all.add(key(4004,2500,1801,2501,1800))
        var oldCalls=0;var newCalls=0;var multi=0
        val bases=listOf(MnBox(-3000,-2000,3000,2000),MnBox(-17000,-12000,17000,12000),
            MnBox(-350,-301,351,302))
        for(base in bases){
            val old=MnMotionCache({q->MnMotionLoad(direct(all,q))})
            val new=MnMotionCache({q->MnMotionLoad(direct(all,q))},adaptive=true)
            for(step in motionSteps(base)){
                val a=direct(all,step.box);val b=old.query(step.box);val c=new.query(step.box)
                assertEquals(a,b.keys);assertEquals(a,c.keys);assertEquals(b.coverage,c.coverage)
                assertEquals(b.retainedKeys,c.retainedKeys)
                if(b.mode=="incremental" && b.loads>=2){
                    multi++;assertEquals("adaptive_refill",c.mode);assertEquals(1,c.loads)
                }else{assertEquals(b.mode,c.mode);assertEquals(b.loads,c.loads)}
                oldCalls+=b.loads;newCalls+=c.loads
            }
        }
        assertTrue(multi>0);assertTrue(newCalls<oldCalls)
    }

    @Test fun failureDoesNotPublishCoverageAndCapFallsBack() {
        val all=setOf(key(1,-20000,0,20000,0),key(3,0,-20000,0,20000))
        var fail=false
        val cache=MnMotionCache({q->check(!fail);MnMotionLoad(direct(all,q))},adaptive=true)
        val old=MnBox(-1000,-1000,1000,1000)
        val expanded=MnBox(-6000,-6000,6000,6000)
        assertEquals("initial",cache.query(old).mode)
        fail=true
        assertTrue(runCatching { cache.query(expanded) }.isFailure)
        assertEquals("hit",cache.query(old).mode)
        fail=false
        assertEquals("adaptive_refill",cache.query(expanded).mode)
        val cap=MnMotionCache({q->MnMotionLoad(direct(all,q))},1,adaptive=true)
        val r=cap.query(old)
        assertEquals("bypass_cap",r.mode);assertEquals(2,r.loads)
        assertEquals(direct(all,old),r.keys);assertNull(r.coverage)
    }

    @Test fun allOrdersBalanced() {
        val counts=HashMap<List<Int>,Int>()
        for(i in 0 until 12)for(j in 0 until 40){
            val o=motionArmOrder(i,j)
            assertEquals(listOf(0,1,2),o.sorted())
            counts[o]=(counts[o]?:0)+1
        }
        assertEquals(6,counts.size);assertTrue(counts.values.all { it==80 })
    }
}
