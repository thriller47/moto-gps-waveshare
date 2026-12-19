package com.motogps.android.viewmodel

import org.junit.Assert.*
import org.junit.Test

class SmartStopBudgetTest {
    private val origin = 44.0 to 7.0
    private val finish = 44.12 to 7.0
    private val request = SmartStopRequest(SmartStopKind.COFFEE, SmartStopWhen.TIME, 10, 5, 3)
    private val stop = PlaceSearchResult("Bar", "", "", 44.06, 7.0, smartStopRequest = request)
    private val reference = SmartStopRoute(listOf(origin, finish),
        listOf(SmartStopRoute.Leg(1, 13_000, 1200)), 13_000, 1200)

    private fun proposed(extraM: Long = 500, extraS: Long = 120,
                         arrivalS: Long = 600, snapLon: Double = 7.0): SmartStopRoute =
        SmartStopRoute(listOf(origin, stop.latitude to snapLon, finish),
            listOf(SmartStopRoute.Leg(1, 6500, arrivalS),
                SmartStopRoute.Leg(2, 6500 + extraM, 1200 + extraS - arrivalS)),
            13_000 + extraM, 1200 + extraS)

    private fun read(route: SmartStopRoute, legs: Int): SmartStopRoute {
        require(route.legs.size == legs)
        return route
    }

    @Test fun commitsExactVerifiedRouteNotAnotherReroute() {
        val final = proposed()
        val calls = mutableListOf<List<PlaceSearchResult>>()
        val accepted = mutableListOf<SmartStopCandidate>()
        val result = SmartStopBudget.verified(listOf(stop),
            calculate = { stops ->
                calls.add(stops)
                if (stops.isEmpty()) reference else final
            },
            read = ::read,
            onValidated = { candidate, _ -> accepted.add(candidate) })
        assertSame(final, result)
        assertEquals(listOf(listOf(stop), emptyList<PlaceSearchResult>()), calls)
        assertEquals(120L, accepted.single().extraSeconds)
        assertEquals(500L, accepted.single().extraDistanceM)
    }

    @Test fun rejectsNewRouteThatExceedsEitherLimitOrLosesAccess() {
        for (invalid in listOf(
            proposed(extraS = 301),
            proposed(extraM = 3001),
            proposed(snapLon = 7.01),
            proposed(arrivalS = 1201)
        )) {
            assertThrows(IllegalArgumentException::class.java) {
                SmartStopBudget.verified(listOf(stop),
                    calculate = { if (it.isEmpty()) reference else invalid },
                    read = ::read)
            }
        }
        // Exactly the user-provided maximum is accepted.
        assertNotNull(SmartStopBudget.evaluate(request, reference,
            proposed(extraM = 3000, extraS = 300), 0, stop))
    }

    @Test fun checksEachStopAgainstSameRemainingOrderedItinerary() {
        val soon = SmartStopRequest(SmartStopKind.FUEL, SmartStopWhen.SOON, 0, 3, 2)
        val a = stop.copy(name = "A", latitude = 44.04, smartStopRequest = soon)
        val b = stop.copy(name = "B", latitude = 44.08, smartStopRequest = soon)
        val final = SmartStopRoute(listOf(origin, a.latitude to a.longitude,
            b.latitude to b.longitude, finish),
            listOf(SmartStopRoute.Leg(1, 5000, 300), SmartStopRoute.Leg(2, 5000, 300),
                SmartStopRoute.Leg(3, 5000, 300)), 15_000, 900)
        val calls = mutableListOf<List<PlaceSearchResult>>()
        val result = SmartStopBudget.verified(listOf(a,b),
            calculate = { stops ->
                calls.add(stops)
                if (stops.size == 2) final else {
                    val p = stops.single()
                    SmartStopRoute(listOf(origin, p.latitude to p.longitude, finish),
                        listOf(SmartStopRoute.Leg(1,7000,420),SmartStopRoute.Leg(2,7000,420)),
                        14_000,840)
                }
            }, read = ::read)
        assertSame(final, result)
        assertEquals(listOf(listOf(a,b), listOf(b), listOf(a)), calls)
    }

    @Test fun failureDoesNotMutateDraftOrDropRequest() {
        val original = listOf(stop)
        assertThrows(IllegalStateException::class.java) {
            SmartStopBudget.verified(original,
                calculate = { if (it.isEmpty()) throw IllegalStateException("offline unavailable") else proposed() },
                read = ::read)
        }
        assertEquals(listOf(stop), original)
        assertEquals(request, original.single().smartStopRequest)
    }
}
