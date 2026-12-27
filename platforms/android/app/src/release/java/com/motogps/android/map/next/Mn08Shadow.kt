package com.motogps.android.map.next

import android.content.Context
import com.motogps.android.map.MapRoadSegment

/** No shadow provider or diagnostics in release builds. */
@Suppress("UNUSED_PARAMETER")
internal object Mn08Shadow {
    val ready=false
    val autonomous=false
    val contextInvalidated=false
    fun exportLogs(context: Context, zip: java.util.zip.ZipOutputStream) = ""
    fun init(context: Context) {}
    fun coverageRoads(w:Int,s:Int,e:Int,n:Int): List<MapRoadSegment>? = null
    fun select(source:String,w:Int,s:Int,e:Int,n:Int): List<MapRoadSegment> = emptyList()
}
