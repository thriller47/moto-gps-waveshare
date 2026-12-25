package com.motogps.android.viewmodel

import android.content.Context

internal class StopMemory(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("stop_limits_v1", Context.MODE_PRIVATE)
    fun read(kind: SmartStopKind): StopLimits {
        val base = StopLimits.defaults(kind)
        return StopLimits(prefs.getInt(kind.name+"_km",base.km).coerceIn(1,50),
            prefs.getInt(kind.name+"_minutes",base.minutes).coerceIn(1,60),base.radius)
    }
    fun save(kind: SmartStopKind, km: Int, minutes: Int) {
        require(km in 1..50 && minutes in 1..60)
        prefs.edit().putInt(kind.name+"_km",km).putInt(kind.name+"_minutes",minutes).apply()
    }
}
