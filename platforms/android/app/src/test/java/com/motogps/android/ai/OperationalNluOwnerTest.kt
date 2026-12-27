package com.motogps.android.ai

import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.Assert.*
import org.junit.Test

class OperationalNluOwnerTest {
    @Test fun warmReuseAndTenRetirements() {
        repeat(10) {
            val created = AtomicInteger()
            val closed = CountDownLatch(1)
            val closes = AtomicInteger()
            val owner = OperationalNluOwner {
                created.incrementAndGet()
                AutoCloseable { closes.incrementAndGet(); closed.countDown() }
            }
            val first = owner.useResource { it }
            assertSame(first, owner.useResource { it })
            assertEquals(1, created.get())
            owner.retire()
            owner.retire()
            assertTrue(closed.await(5, TimeUnit.SECONDS))
            assertEquals(1, closes.get())
            try { owner.useResource { it }; fail("retired owner reopened") }
            catch (_: CancellationException) {}
            assertEquals(1, created.get())
        }
    }

    @Test fun retireDuringInferenceDoesNotCloseUnderNativeWork() {
        val entered = CountDownLatch(1)
        val unblock = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val owner = OperationalNluOwner { AutoCloseable { closed.countDown() } }
        val inference = thread {
            owner.useResource {
                entered.countDown()
                check(unblock.await(5, TimeUnit.SECONDS))
                check(closed.count == 1L)
            }
        }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            owner.retire()
            assertEquals(1L, closed.count)
        } finally { unblock.countDown(); inference.join(5000) }
        assertFalse(inference.isAlive)
        assertTrue(closed.await(5, TimeUnit.SECONDS))
        try { owner.useResource { it }; fail("retired owner reopened") }
        catch (_: CancellationException) {}
    }

    @Test fun replacementClosesRetiredSessionBeforeAllocation() {
        val closed = CountDownLatch(1)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val old = OperationalNluOwner { AutoCloseable { closed.countDown() } }
        val inference = thread {
            old.useResource {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
            }
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        old.retire()
        val fresh = OperationalNluOwner {
            check(closed.count == 0L)
            AutoCloseable {}
        }
        try {
            release.countDown()
            fresh.useResource { it }
        } finally {
            release.countDown()
            inference.join(5000)
            fresh.retire()
        }
        assertTrue(closed.await(5, TimeUnit.SECONDS))
    }

    @Test fun retireBeforeFirstUseNeverCreatesResource() {
        val owner = OperationalNluOwner<AutoCloseable> { error("must not create") }
        owner.retire()
        try { owner.useResource { it }; fail("retired owner opened") }
        catch (_: CancellationException) {}
    }
}
