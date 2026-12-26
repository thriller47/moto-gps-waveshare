package com.motogps.android.map.next

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * One global live request, no queued JNI calls. A timed-out caller releases
 * only its half of the lease. The native owner may still be running.
 * Late completion is reported exactly once, regardless of which half exits first.
 */
internal class Mn12Slot<T : Any> {
    private val active = AtomicReference<Lease<T>?>(null)

    fun acquire(now: Long, onLate: (T) -> Unit): Lease<T>? {
        val lease = Lease(now, onLate) { active.compareAndSet(it, null) }
        return lease.takeIf { active.compareAndSet(null, it) }
    }

    fun ageMs(now: Long): Long? = active.get()?.let {
        ((now - it.startedNs) / 1_000_000L).coerceAtLeast(0L)
    }

    class Lease<T : Any> internal constructor(
        val startedNs: Long,
        private val onLate: (T) -> Unit,
        private val release: (Lease<T>) -> Unit
    ) {
        private val remaining = AtomicInteger(2)
        private val abandoned = AtomicBoolean()
        private val completion = AtomicReference<T?>(null)
        private val reported = AtomicBoolean()

        fun callerFinished(timedOutOrInterrupted: Boolean) {
            if (timedOutOrInterrupted) abandoned.set(true)
            try { reportLate() } finally { finish() }
        }

        fun workerFinished(value: T) {
            completion.set(value)
            try { reportLate() } finally { finish() }
        }

        private fun reportLate() {
            if (!abandoned.get()) return
            val value = completion.get() ?: return
            if (reported.compareAndSet(false, true)) onLate(value)
        }

        private fun finish() {
            if (remaining.decrementAndGet() == 0) release(this)
        }
    }
}

/** Only an identical previously accepted window can be reused. Native query
 * monotonicity on contained windows is not established; never fabricate coverage. */
internal class Mn12LastGood<T : Any> {
    private data class Value<T>(val box: MnBox, val acceptedNs: Long, val value: T)
    private val last = AtomicReference<Value<T>?>(null)

    fun remember(box: MnBox, now: Long, value: T) {
        last.set(Value(box, now, value))
    }

    fun get(box: MnBox, now: Long): T? = last.get()?.takeIf {
        it.box == box && now - it.acceptedNs in 0L..10_000_000_000L
    }?.value

    fun clear() { last.set(null) }
}
