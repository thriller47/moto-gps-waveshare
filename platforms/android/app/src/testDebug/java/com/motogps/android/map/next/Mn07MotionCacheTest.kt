package com.motogps.android.map.next

import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class Mn07MotionCacheTest {
    private val attr=MnAttrs(3,50,false,0,0,false)
    private fun key(id: Long,x: Int,y: Int,u: Int,v: Int)=
        structuredKey(id,MnPoint(x,y,id),MnPoint(u,v,id+1),attr)
    private fun direct(all: Set<MnSegmentKey>,box: MnBox)=
        all.filterTo(HashSet()) { hitScalar(it.a,it.b,box) }

    @Test fun motionAcrossSeamsAndJumps() {
        val rng=Random(7081)
        val all=HashSet<MnSegmentKey>()
        repeat(3000) { i ->
            all.add(key(i.toLong()+1,rng.nextInt(-60000,60001),rng.nextInt(-60000,60001),
                rng.nextInt(-60000,60001),rng.nextInt(-60000,60001)))
        }
        // Unaligned very short ways, exact seam tangencies, opposite directions, very long segments.
        all.add(key(4001,-100000,0,100000,0))
        all.add(key(4002,0,-100000,0,100000))
        all.add(key(4003,2500,1800,2500,1800))
        all.add(key(4004,2500,1801,2501,1800))
        val seen=HashSet<String>()
        val bases=listOf(MnBox(-3000,-2000,3000,2000),MnBox(-17000,-12000,17000,12000),
            MnBox(-350,-301,351,302))
        for(base in bases) {
            var calls=0
            val cache=MnMotionCache({ q -> calls++;MnMotionLoad(direct(all,q),100) })
            val steps=motionSteps(base)
            assertEquals(40,steps.size)
            assertEquals(base,steps.first().box)
            for(step in steps) {
                val before=calls
                val result=cache.query(step.box)
                seen.add(result.mode)
                assertEquals(direct(all,step.box),result.keys)
                assertEquals(calls-before,result.loads)
                assertEquals(result.loads*100L,result.wireBytes)
                assertTrue(result.retainedKeys<=MN07D_MAX_KEYS)
            }
        }
        assertTrue(seen.containsAll(listOf("initial","hit","incremental","jump")))
    }

    @Test fun stripsCoverAndFailClosedOnCap() {
        val old=MnBox(-10,-10,10,10);val target=MnBox(-15,-5,15,20)
        val strips=uncoveredStrips(target,old)
        assertTrue(strips.size<=4)
        for(x in target.w..target.e)for(y in target.s..target.n) {
            val point=MnBox(x,y,x,y)
            assertTrue(containsBox(old,point)||strips.any { containsBox(it,point) })
        }
        val all=setOf(key(1,-10,0,10,0),key(3,0,-10,0,10))
        val cache=MnMotionCache({q->MnMotionLoad(direct(all,q))},1)
        val box=MnBox(-20,-20,20,20)
        val r=cache.query(box)
        assertEquals("bypass_cap",r.mode)
        assertEquals(all,r.keys)
        assertEquals(0,r.retainedKeys)
        assertNull(r.coverage)
        assertEquals(2,r.loads)
        assertEquals("bypass_cap",cache.query(box).mode)
    }

    @Test fun emptyCacheAndFailedRefreshAreNotPartial() {
        var fail=false
        val cache=MnMotionCache({_->check(!fail);MnMotionLoad(emptySet())})
        val box=MnBox(-100,-100,100,100)
        assertEquals("initial",cache.query(box).mode)
        assertEquals("hit",cache.query(box).mode)
        fail=true
        assertTrue(runCatching { cache.query(MnBox(10000,10000,11000,11000)) }.isFailure)
        // Old proven coverage remains usable, no promise of the failed region.
        assertEquals("hit",cache.query(box).mode)
        fail=false
        assertEquals("jump",cache.query(MnBox(10000,10000,11000,11000)).mode)
        val boundary=MnBox(179999000,0,179999900,100)
        val result=cache.query(boundary)
        assertEquals("bypass_bounds",result.mode)
        assertNull(result.coverage)
    }

    @Test fun membershipCachesPositiveAndNegativeAndEvictsLru() {
        val cache=MnMembershipCache(2)
        val dst=HashMap<Long,MnAttrs>()
        assertFalse(cache.resolve(1,dst))
        cache.remember(1,attr)
        cache.remember(2,null)
        assertTrue(cache.resolve(2,dst));assertFalse(dst.containsKey(2))
        assertTrue(cache.resolve(1,dst));assertEquals(attr,dst[1])
        cache.remember(3,attr.copy(replaces=true))
        assertFalse(cache.resolve(2,dst))
        assertTrue(cache.resolve(3,dst))
        assertTrue(checkNotNull(dst[3]).replaces)
        assertEquals(2,cache.size)
        assertEquals(3L,cache.hits)
        assertEquals(2L,cache.misses)
        assertEquals(1L,cache.evictions)
    }
}
