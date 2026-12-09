package com.motogps.android.ui

import com.motogps.android.jni.MotoBLENavigationSnapshot

/**
 * Camera eligibility is distinct from turn guidance. Arrival ends routing
 * progress and maneuver zoom, not physical movement of the motorcycle.
 * A future free-map producer can supply its own camera session without
 * requiring a destination or manufacturing a routed itinerary.
 */
internal object RenderCameraPolicy {
    fun canTrack(snapshot: MotoBLENavigationSnapshot): Boolean {
        if (!snapshot.hasFix || snapshot.gnssStale) return false
        return when(snapshot.stateName) {
            "navigating" -> !snapshot.offRoute
            // The previous route's offRoute flag is no longer meaningful.
            "arrived", "free" -> true
            else -> false
        }
    }

    fun canFuse(snapshot: MotoBLENavigationSnapshot): Boolean =
        canTrack(snapshot) && snapshot.speedDeciKPH >= 72
}
