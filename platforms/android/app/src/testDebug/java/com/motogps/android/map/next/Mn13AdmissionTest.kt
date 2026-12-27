package com.motogps.android.map.next

import org.junit.Test

class Mn13AdmissionTest {
    private class Clock {
        var ns = 0L
        var onPause: () -> Unit = {}
        fun admission() = Mn13Admission({ ns }, { ns += it * 1_000_000L; onPause() })
    }

    @Test fun bleNeverWaitsEvenWhenBusy() {
        val c = Clock()
        val a = c.admission()
        check(a.acquire<String>(false, { true }) { null } == null)
        check(a.attempts == 1 && c.ns == 0L && a.waitMs == 0.0)
    }

    @Test fun alignedConsumersBothServedWithoutOverlap() {
        val c = Clock()
        val slot = Mn12Slot<String>()
        val ble = checkNotNull(slot.acquire(c.ns) {})
        c.onPause = {
            if (c.ns == 60_000_000L) {
                ble.workerFinished("ok")
                ble.callerFinished(false)
            }
        }
        val a = c.admission()
        val android = checkNotNull(a.acquire(true, { true }) { slot.acquire(it) {} })
        check(a.attempts == 1 && a.waitMs == 60.0)
        check(slot.acquire(c.ns) {} == null)
        android.workerFinished("ok")
        android.callerFinished(false)
        check(slot.ageMs(c.ns) == null)
    }

    @Test fun androidRecoversBusyWithinBudget() {
        val c = Clock()
        val slot = Mn12Slot<String>()
        val ble = checkNotNull(slot.acquire(c.ns) {})
        c.onPause = {
            if (c.ns == 80_000_000L) {
                ble.workerFinished("ok")
                ble.callerFinished(false)
            }
        }
        val a = c.admission()
        val android = checkNotNull(a.acquire(true, { true }) { slot.acquire(it) {} })
        check(a.attempts == 2 && a.waitMs == 80.0)
        android.workerFinished("ok")
        android.callerFinished(false)
    }

    @Test fun longNativeOwnerNeverAbandonedByAdmission() {
        val c = Clock()
        val slot = Mn12Slot<String>()
        val ble = checkNotNull(slot.acquire(c.ns) {})
        ble.callerFinished(true)
        val a = c.admission()
        check(a.acquire(true, { true }) { slot.acquire(it) {} } == null)
        check(a.attempts == 6 && a.waitMs == 160.0)
        check(slot.acquire(c.ns) {} == null)
        ble.workerFinished("late")
        check(slot.ageMs(c.ns) == null)
    }

    @Test fun disabledDuringPhaseDoesNotAcquire() {
        val c = Clock()
        var enabled = true
        c.onPause = { enabled = false }
        val a = c.admission()
        check(a.acquire<String>(true, { enabled }) { error("must not acquire") } == null)
        check(a.attempts == 0)
    }

    @Test fun interruptionAndOversleepDoNotAcquire() {
        val interrupted = Mn13Admission({ 0L }, { throw InterruptedException() })
        try {
            interrupted.acquire<String>(true, { true }) { error("must not acquire") }
            error("expected interruption")
        } catch (_: InterruptedException) {
            check(interrupted.attempts == 0)
        }
        val c = Clock()
        c.onPause = { c.ns += 200_000_000L }
        val a = c.admission()
        check(a.acquire<String>(true, { true }) { error("must not acquire") } == null)
        check(a.attempts == 0)
    }
}
