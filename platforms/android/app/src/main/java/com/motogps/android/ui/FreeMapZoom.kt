package com.motogps.android.ui

/** A road-only camera has no maneuver to anticipate. Use a gentle continuous
 * speed scale and the same display-clock zoom follower as guided navigation. */
internal object FreeMapZoom {
    fun target(speedDeciKph: Int): Double =
        1.0+0.65*(1.0-((speedDeciKph.coerceAtLeast(0)-200.0)/650.0).coerceIn(0.0,1.0))
}
