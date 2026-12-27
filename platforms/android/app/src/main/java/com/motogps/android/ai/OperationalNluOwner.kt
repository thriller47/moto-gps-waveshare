package com.motogps.android.ai

import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** One generation of the operational model. No native close on Main. */
internal class OperationalNluOwner<T : AutoCloseable>(private val create: () -> T) {
    private val retired = AtomicBoolean(false)
    private var resource: T? = null

    fun <R> useResource(block: (T) -> R): R = synchronized(lane) {
        drainRetired()
        if (retired.get()) throw CancellationException("Owner NLU dismesso")
        val current = resource ?: create().also { resource = it }
        if (retired.get()) throw CancellationException("Owner NLU dismesso")
        block(current)
    }

    /** Reject new work immediately; wait for any active inference off Main. */
    fun retire() {
        if (!retired.compareAndSet(false, true)) return
        retiredOwners.add(this)
        cleanup.execute { synchronized(lane) { drainRetired() } }
    }

    // Only called while holding the operational lane on a background worker.
    private fun releaseResource() {
        val current = resource
        resource = null
        current?.close()
    }

    private companion object {
        // Serialize operational owners (not the independent shadow worker).
        // Drain retired sessions before a replacement can allocate native RAM,
        // even when a rapid C7 switch follows a cancelled blocking inference.
        val lane = Any()
        val retiredOwners = ConcurrentLinkedQueue<OperationalNluOwner<*>>()
        fun drainRetired() {
            while (true) {
                val owner = retiredOwners.poll() ?: return
                owner.releaseResource()
            }
        }
        val cleanup = Executors.newSingleThreadExecutor { task ->
            Thread(task, "MotoNluCleanup").apply { isDaemon = true }
        }
    }
}
