package com.motogps.android.viewmodel

import com.motogps.android.routing.RoutePreferences
import com.motogps.android.routing.RouteStyle

internal object ExplorerRoutingPreferences {
    fun resolve(current: RoutePreferences, profile: ExplorerProfile,
                voicePreferences: RoutePreferences?): RoutePreferences =
        voicePreferences ?: current.copy(
            style = if (profile == ExplorerProfile.PANORAMA) RouteStyle.PANORAMIC else RouteStyle.TOURING,
            curveLevel = if (profile == ExplorerProfile.CURVES) 3 else 1)
}
