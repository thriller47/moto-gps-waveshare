package com.motogps.android.map.next

import android.content.Context
import com.motogps.android.map.MapRoadSegment

/** No shadow provider or diagnostics in release builds. */
@Suppress("UNUSED_PARAMETER")
internal object Mn08Shadow {
    val ready=false
    fun init(context: Context) {}
    fun offer(source: String,w: Int,s: Int,e: Int,n: Int,roads: List<MapRoadSegment>,legacyMs: Double) {}
}
