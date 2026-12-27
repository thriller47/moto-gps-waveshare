package com.motogps.android.viewmodel

/** A permanent Next failure invalidates the last drawable road context
 * even at the same GPS position. Busy/timeout does not set that latch. */
internal object AndroidRoadContextPolicy {
    fun visible(permanentlyInvalidated: Boolean, distanceMeters: Double): Boolean =
        !permanentlyInvalidated && distanceMeters.isFinite() && distanceMeters in 0.0..1200.0
}
