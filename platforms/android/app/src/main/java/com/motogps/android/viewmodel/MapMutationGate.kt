package com.motogps.android.viewmodel

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** A cancelled writer still owns the lease until its coroutine actually completes. */
internal class MapMutationGate {
    enum class Kind { DOWNLOAD, IMPORT, PURGE }
    private data class Lease(val job: Job, val kind: Kind)
    private var lease: Lease? = null
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()

    @Synchronized fun kind(): Kind? = lease?.kind

    @Synchronized fun start(scope: CoroutineScope, kind: Kind, block: suspend CoroutineScope.() -> Unit): Boolean {
        if (lease != null) return false
        val job = scope.launch(start = CoroutineStart.LAZY, block = block)
        lease = Lease(job, kind)
        _busy.value = true
        // Also runs when the scope was already cancelled and the body never starts.
        job.invokeOnCompletion {
            synchronized(this) {
                if (lease?.job === job) {
                    lease = null
                    _busy.value = false
                }
            }
        }
        job.start()
        return true
    }

    @Synchronized fun cancel(onRequested: (Kind) -> Unit) {
        val current = lease ?: return
        if (current.kind == Kind.PURGE || !current.job.isActive) return
        onRequested(current.kind)
        current.job.cancel()
    }
}
