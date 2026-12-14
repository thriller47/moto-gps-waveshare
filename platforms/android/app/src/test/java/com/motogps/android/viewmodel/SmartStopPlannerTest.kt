package com.motogps.android.viewmodel

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SmartStopPlannerTest {
    private fun place(name: String, lat: Double, lon: Double = 7.0) =
        PlaceSearchResult(name, "", "", lat, lon)

    private val origin = 44.0 to 7.0
    private val mandatory = place("Tappa obbligatoria",44.09)
    private val destination = place("Arrivo",44.18)
    private val baseline = SmartStopRoute(
        listOf(origin, mandatory.latitude to mandatory.longitude,
            destination.latitude to destination.longitude),
        listOf(SmartStopRoute.Leg(1,10_000,600),SmartStopRoute.Leg(2,10_000,1200)),
        20_000,1800)

    @Test fun timingUsesLegDurationsNotUniformDistance() {
        assertEquals(600.0,baseline.timeAt(baseline.chainage[1]),0.01)
        assertEquals(10_000.0,baseline.distanceAt(baseline.chainage[1]),0.01)
        assertEquals(1,baseline.legAt(baseline.shapeAt(1200.0,baseline::timeAt)))
    }

    @Test fun verifiesActualDetourAndPreservesOrderedStops() = runBlocking {
        val good = place("Caffè vicino",44.135)
        val bad = place("Deviazione lunga",44.136,7.004)
        val routed = mutableListOf<List<PlaceSearchResult>>()
        val result = SmartStopPlanner.search(
            SmartStopRequest(SmartStopKind.COFFEE,SmartStopWhen.TIME,20,5,3),
            destination,listOf(mandatory),
            route = { stops ->
                routed.add(stops)
                if (stops.size==1) baseline else {
                    val candidate=stops.last()
                    val extra=if(candidate==good) 120L else 600L
                    SmartStopRoute(listOf(origin,
                        mandatory.latitude to mandatory.longitude,
                        candidate.latitude to candidate.longitude,
                        destination.latitude to destination.longitude),
                        listOf(SmartStopRoute.Leg(1,10_000,600),
                            SmartStopRoute.Leg(2,5_000,600),
                            SmartStopRoute.Leg(3,5_500,600+extra)),
                        20_500,1800+extra)
                }
            },
            lookup = { _,_,_ -> listOf(good,bad,mandatory) })
        assertEquals(2,result.tested)
        assertEquals(1,result.candidates.size)
        assertEquals(good,result.candidates.single().place)
        assertEquals(1,result.candidates.single().insertAt)
        assertEquals(1200L,result.candidates.single().arrivalSeconds)
        assertEquals(120L,result.candidates.single().extraSeconds)
        assertEquals(500L,result.candidates.single().extraDistanceM)
        assertEquals(baseline.points, result.baselinePoints)
        assertEquals(listOf(origin, mandatory.latitude to mandatory.longitude,
            good.latitude to good.longitude, destination.latitude to destination.longitude),
            result.candidates.single().routePoints)
        assertTrue(routed.drop(1).all { it.first()==mandatory })
    }

    @Test fun boundedSearchAndRejectsBadSnap() = runBlocking {
        val points=(0 until 20).map { place("POI $it",44.10+it*0.002) }
        val result=SmartStopPlanner.search(
            SmartStopRequest(SmartStopKind.VIEWPOINT,SmartStopWhen.DISTANCE,14,10,10),
            destination,listOf(mandatory),
            route = { stops ->
                if(stops.size==1) baseline else SmartStopRoute(
                    listOf(origin, mandatory.latitude to mandatory.longitude,
                        stops.last().latitude to 7.01, destination.latitude to destination.longitude),
                    listOf(SmartStopRoute.Leg(1,10_000,600),SmartStopRoute.Leg(2,4_000,600),
                        SmartStopRoute.Leg(3,6_000,600)),20_000,1800)
            },
            lookup = { _,_,_ -> points })
        assertEquals(SmartStopPlanner.MAX_ROUTE_TESTS,result.tested)
        assertTrue(result.candidates.isEmpty())
    }

    @Test fun repeatedRoadUsesRequestedChainageBand() {
        val loop=SmartStopRoute(listOf(origin,44.09 to 7.0,origin,44.09 to 7.0),
            listOf(SmartStopRoute.Leg(1,10_000,600),SmartStopRoute.Leg(2,10_000,600),
                SmartStopRoute.Leg(3,10_000,600)),30_000,1800)
        val p=44.045 to 7.0
        val match=requireNotNull(loop.project(p,loop.chainage[2],loop.shapeM,loop.shapeM*0.8))
        assertEquals(2,loop.legAt(match.first))
        assertEquals(0.0,match.second,1.0)
    }
}
