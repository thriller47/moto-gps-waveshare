package com.motogps.android.map.next

/**
 * Stagger the two GPS-driven consumers. Only Android waits, outside the
 * exclusive lease and on its existing IO caller. No queued native work.
 * The elapsed budget is separate from the native execution timeout.
 */
internal class Mn13Admission(
    private val nowNs: () -> Long = System::nanoTime,
    private val pauseMs: (Long) -> Unit = { Thread.sleep(it) }
) {
    var attempts = 0
        private set
    var waitMs = 0.0
        private set

    fun <T : Any> acquire(
        android: Boolean,
        allowed: () -> Boolean,
        tryAcquire: (Long) -> T?
    ): T? {
        val start = nowNs()
        try {
            if (!allowed()) return null
            if (android) pauseMs(60)
            while (allowed()) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val now = nowNs()
                if (android && now - start > 160_000_000L) return null
                attempts++
                tryAcquire(now)?.let { return it }
                if (!android) return null
                val remainingMs = (160_000_000L - (nowNs() - start)) / 1_000_000L
                if (remainingMs <= 0L) return null
                pauseMs(minOf(20L, remainingMs))
            }
            return null
        } finally {
            waitMs = (nowNs() - start).coerceAtLeast(0L) / 1e6
        }
    }
}
