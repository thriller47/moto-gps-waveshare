package com.motogps.android.viewmodel

import com.motogps.android.routing.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToLong

class AutomaticRouteHintsTest {
    private val origin = 45.0 to 7.0
    private val stop = PlaceSearchResult("Automatico","","",45.01,7.0,automaticRouteHint=true)
    private fun shape(vararg points: Pair<Double,Double>): String = buildString {
        var la = 0L
        var lo = 0L
        fun appendDelta(d: Long) {
            var n = if(d<0) (d shl 1).inv() else d shl 1
            while(n>=32) { append(((n and 31) or 32).toInt().plus(63).toChar()); n = n shr 5 }
            append((n+63).toInt().toChar())
        }
        for(p in points) {
            val a=(p.first*1e6).roundToLong(); val b=(p.second*1e6).roundToLong()
            appendDelta(a-la); appendDelta(b-lo); la=a; lo=b
        }
    }
    private fun raw(endpoint: Pair<Double,Double>): JSONObject {
        fun leg(a: Pair<Double,Double>, b: Pair<Double,Double>) =
            JSONObject().put("shape",shape(a,b)).put("summary",JSONObject().put("length",2))
        return JSONObject().put("trip",JSONObject().put("summary",JSONObject().put("length",4))
            .put("legs",JSONArray().put(leg(origin,endpoint)).put(leg(endpoint,origin))))
    }
    @Test fun validatedSnapDrivesArrivalWithoutMovingManualStop() {
        for(provider in listOf("valhalla-local","valhalla-online")) for(m in listOf(50,100,299)) {
            val snapped=(stop.latitude+m/111195.0) to stop.longitude
            val response=raw(snapped)
            ValhallaRouteValidation.requireValid(response,listOf(origin,stop.latitude to stop.longitude,origin),false)
            val route=ValhallaRouteAdapter.toMotoRoute(response,origin.first,origin.second,
                origin.first,origin.second,provider).getJSONObject("route")
            val target=AutomaticRouteHints.targets(route,listOf(stop)).getValue(1)
            assertEquals(1,ValhallaRouteLocations.nextIndex(0,listOf(target),snapped.first,snapped.second))
            assertTrue(AutomaticRouteHints.targets(route,listOf(stop.copy(automaticRouteHint=false))).isEmpty())
            if(m>60) assertEquals(0,ValhallaRouteLocations.nextIndex(0,listOf(stop.latitude to stop.longitude),snapped.first,snapped.second))
        }
    }
    @Test fun excessiveSnapAndWrongLegOrderRejected() {
        val far=(stop.latitude+301/111195.0) to stop.longitude
        assertTrue(runCatching { ValhallaRouteValidation.requireValid(raw(far),
            listOf(origin,stop.latitude to stop.longitude,origin),false) }.isFailure)
        val route=ValhallaRouteAdapter.toMotoRoute(raw(far),origin.first,origin.second,
            origin.first,origin.second).getJSONObject("route")
        assertTrue(runCatching { AutomaticRouteHints.targets(route,listOf(stop)) }.isFailure)
        route.getJSONArray("leg_summaries").getJSONObject(0).put("end_point_index",0)
        assertTrue(runCatching { AutomaticRouteHints.targets(route,listOf(stop)) }.isFailure)
    }
}
