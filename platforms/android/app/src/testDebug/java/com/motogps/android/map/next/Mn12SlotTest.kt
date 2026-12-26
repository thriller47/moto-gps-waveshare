package com.motogps.android.map.next

import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

class Mn12SlotTest {
    @Test fun timeoutDoesNotReleaseNativeOwner() {
        val slot=Mn12Slot<String>()
        val late=mutableListOf<String>()
        val first=checkNotNull(slot.acquire(10,late::add))
        first.callerFinished(true)
        repeat(100) { check(slot.acquire(20,late::add)==null) }
        check(slot.ageMs(1_000_010)==1L)
        first.workerFinished("ok")
        check(late==listOf("ok"))
        val subsequent=checkNotNull(slot.acquire(30,late::add))
        subsequent.workerFinished("normal")
        check(slot.acquire(40,late::add)==null)
        subsequent.callerFinished(false)
        check(late==listOf("ok") && slot.ageMs(50)==null)
    }

    @Test fun completionBeforeTimeoutNotificationStillReported() {
        val slot=Mn12Slot<String>()
        val late=mutableListOf<String>()
        val lease=checkNotNull(slot.acquire(0,late::add))
        lease.workerFinished("cache_parity")
        check(slot.acquire(1,late::add)==null)
        lease.callerFinished(true)
        check(late==listOf("cache_parity"))
        check(slot.ageMs(2)==null)
    }

    @Test fun concurrentHalfCompletionReportsOnce() {
        repeat(100) {
            val slot=Mn12Slot<String>()
            val count=AtomicInteger()
            val lease=checkNotNull(slot.acquire(0){count.incrementAndGet()})
            val start=CountDownLatch(1)
            val a=Thread{start.await();lease.callerFinished(true)}
            val b=Thread{start.await();lease.workerFinished("success")}
            a.start();b.start();start.countDown()
            a.join(1000);b.join(1000)
            check(!a.isAlive&&!b.isAlive&&count.get()==1&&slot.ageMs(1)==null)
        }
    }

    @Test fun lastGoodRequiresIdenticalFreshWindow() {
        val saved=Mn12LastGood<List<Int>>()
        val a=MnBox(-100,-100,100,100)
        val inside=MnBox(-90,-90,90,90)
        val shifted=MnBox(-90,-100,110,100)
        saved.remember(a,1L,listOf(7))
        check(saved.get(a,10_000_000_001L)==listOf(7))
        check(saved.get(a,10_000_000_002L)==null)
        check(saved.get(inside,2L)==null && saved.get(shifted,2L)==null)
        check(saved.get(a,0L)==null)
        saved.clear()
        check(saved.get(a,2L)==null)
    }
}
