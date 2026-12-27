package com.motogps.android.viewmodel

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test

class MapMutationGateTest {
    @Test fun cancelledBlockingWriterHoldsLeaseUntilExit() = runBlocking {
        val gate = MapMutationGate()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val published = java.util.concurrent.atomic.AtomicBoolean(false)
        assertTrue(gate.start(this, MapMutationGate.Kind.DOWNLOAD) {
            withContext(Dispatchers.IO) {
                val job = currentCoroutineContext()[Job]!!
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS)) // non-cooperative HTTP
                job.ensureActive() // before publish
                published.set(true)
            }
        })
        try {
            withContext(Dispatchers.IO) { assertTrue(entered.await(5, TimeUnit.SECONDS)) }
            gate.cancel { assertEquals(MapMutationGate.Kind.DOWNLOAD, it) }
            assertTrue(gate.busy.value)
            assertFalse(gate.start(this, MapMutationGate.Kind.PURGE) { error("purge raced") })
            assertFalse(gate.start(this, MapMutationGate.Kind.IMPORT) { error("import raced") })
            assertFalse(gate.start(this, MapMutationGate.Kind.DOWNLOAD) { error("second writer raced") })
        } finally { release.countDown() }
        withTimeout(5000) { gate.busy.first { !it } }
        assertFalse(published.get())
        assertTrue(gate.start(this, MapMutationGate.Kind.PURGE) {})
        withTimeout(5000) { gate.busy.first { !it } }
        assertNull(gate.kind())
    }

    @Test fun cancelledScopeAndNonCancellablePurgeReleaseCorrectly() = runBlocking {
        val gate = MapMutationGate()
        val dead = CoroutineScope(Job().apply { cancel() })
        assertTrue(gate.start(dead, MapMutationGate.Kind.IMPORT) { error("dead scope ran") })
        withTimeout(5000) { gate.busy.first { !it } }
        val release = CompletableDeferred<Unit>()
        assertTrue(gate.start(this, MapMutationGate.Kind.PURGE) { release.await() })
        gate.cancel { error("purge cannot be cancelled by download button") }
        assertTrue(gate.busy.value)
        release.complete(Unit)
        withTimeout(5000) { gate.busy.first { !it } }
        assertNull(gate.kind())
    }
}
