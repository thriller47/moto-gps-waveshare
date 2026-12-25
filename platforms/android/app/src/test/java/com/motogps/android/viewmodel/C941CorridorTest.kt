package com.motogps.android.viewmodel

import kotlinx.coroutines.runBlocking
import org.junit.Test

class C941CorridorTest {
    private fun point(km: Double) = 0.0 to km*1000/111195
    private fun hotel(km: Double, offset: Double) =
        PlaceSearchResult("hotel $km/$offset","","",offset*1000/111195,point(km).second)
    private val request = StopLimits.defaults(SmartStopKind.HOTEL).applyTo(
        SmartStopRequest(SmartStopKind.HOTEL,SmartStopWhen.HALF),emptyList())
    private val baseline = SmartStopRoute(listOf(point(0.0),point(1000.0)),
        listOf(SmartStopRoute.Leg(1,1000000,36000)),1000000,36000)

    private suspend fun search(items: List<PlaceSearchResult>, r: SmartStopRequest,
                               previous: List<PlaceSearchResult>? = null): SmartStopResult {
        var calls = 0
        val result = SmartStopPlanner.searchAlongRoute(r, hotel(1000.0,0.0), emptyList(),
            previous = previous,
            corridor = { route,lo,hi,radius ->
                route.stopWindows(lo,hi,radius).flatMap { window ->
                    items.filter { it.latitude in window.south..window.north && it.longitude in window.west..window.east }
                }
            },
            route = { stops ->
                calls++
                if (stops.isEmpty()) baseline else {
                    val h = stops.single()
                    val m = (h.longitude*111195).toLong()
                    SmartStopRoute(listOf(point(0.0),h.latitude to h.longitude,point(1000.0)),
                        listOf(SmartStopRoute.Leg(1,m+6000,18000),SmartStopRoute.Leg(2,1000000-m+6000,18900)),
                        1012000,36900)
                }
            }, lookup = { _,_,_,_ -> error("Unexpected point lookup") })
        check(result.tested <= 16 && calls == result.tested+1)
        return result
    }

    @Test fun noGapAndNoBoundingBoxFalsePositive() = runBlocking {
        val between = hotel(375.0+125.0/6,0.0)
        val result = search(listOf(between,hotel(500.0,20.2)),request.wider(),emptyList())
        check(result.candidates.single().place == between && result.tested == 1)
        val bend = SmartStopRoute(listOf(point(0.0),0.05 to 0.05,point(10.0)),
            listOf(SmartStopRoute.Leg(2,16000,600)),16000,600)
        check(bend.stopWindows(0.0,bend.shapeM,4).single().north > 0.08)
    }

    @Test fun widenEvenAfterSuccess() = runBlocking {
        val near = hotel(500.0,0.0)
        val outer = hotel(500.0,6.0)
        val items = listOf(near,outer)
        val first = search(items,request)
        check(first.candidates.single().place == near)
        val next = search(items,request.wider(),listOf(near))
        check(next.candidates.map { it.place }.toSet() == items.toSet())
        val busy = search(items + (1..80).map { hotel(500.0+it*0.1,0.0) },request.wider(),listOf(near))
        check(busy.tested == 16 && busy.candidates.any { it.place == outer })
        val fixed = request.copy(maxExtraKm=5,fixedKm=true)
        check(search(items,fixed.wider(),emptyList()).candidates.isEmpty())
    }
}
