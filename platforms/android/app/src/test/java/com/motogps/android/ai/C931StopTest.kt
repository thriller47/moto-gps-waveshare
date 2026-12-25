package com.motogps.android.ai

import com.motogps.android.viewmodel.*
import org.junit.Test

class C931StopTest {
    private fun stop(tail: String): SmartStopRequest {
        val proposal = C7Runtime.routeProposal("andiamo a reggio calabria fermandoci $tail", { null }) { _,_ -> false }
            as C7AndroidBridge.Proposal.RouteWithStop
        check(proposal.baseIntent.destination == "reggio calabria")
        return C7Runtime.stop(proposal.pendingStop)
    }

    @Test fun staysAndSightseeing() {
        for ((words, kind) in mapOf(
            "dormire" to SmartStopKind.HOTEL, "un hotel" to SmartStopKind.HOTEL,
            "un lago" to SmartStopKind.LAKE, "una spiaggia" to SmartStopKind.BEACH,
            "visitare un castello" to SmartStopKind.CASTLE, "le terme" to SmartStopKind.SPA,
            "vedere una cascata" to SmartStopKind.WATERFALL, "un museo" to SmartStopKind.MUSEUM
        )) check(stop("a metà strada per $words") == SmartStopRequest(kind, SmartStopWhen.HALF, 0, 5, 2))
        check(stop("per un albergo tra cinque ore").value == 300)
        check(stop("per pernottare tra 300 km").timing == SmartStopWhen.DISTANCE)
        check(stop("a metà strada al lago").kind == SmartStopKind.LAKE)
        val edit = C7Runtime.edit("aggiungi una sosta per dormire tra tre ore") as ContextualRouteCommand.FindStop
        check(edit.request.kind == SmartStopKind.HOTEL && edit.request.value == 180)
        for (tail in listOf("per dormire tra", "a metà strada per un hotel o un lago", "per dormire tra 0 km"))
            check(C7Runtime.routeProposal("vai a pisa fermandoci $tail", { null }) { _,_ -> false } is C7AndroidBridge.Proposal.Clarify)
    }

    @Test fun accessIsOnRoad() {
        val lake = RoadDnaPoi("Lago", "lago", true, 0, 44.0, 8.0, false, 43.99,44.01,7.99,8.01)
        val inside = listOf(44.0 to 8.0, 44.001 to 8.001)
        check(TouristStopAccess.resolve(SmartStopKind.LAKE, lake, inside) == null)
        val road = inside + (44.011 to 8.0)
        check(TouristStopAccess.resolve(SmartStopKind.LAKE, lake, road)?.latitude == 44.011)
        check(TouristStopAccess.resolve(SmartStopKind.BEACH, lake, road) == null)
        check(TouristStopAccess.resolve(SmartStopKind.LAKE, lake, listOf(45.0 to 8.0,46.0 to 8.0)) == null)
    }

    @Test fun midpointBudget() = kotlinx.coroutines.runBlocking {
        val points = listOf(44.0 to 7.0, 44.09 to 7.0, 44.18 to 7.0)
        val baseline = SmartStopRoute(points, listOf(SmartStopRoute.Leg(2,20000,1800)),20000,1800)
        val end = PlaceSearchResult("Arrivo","","",44.18,7.0)
        val place = PlaceSearchResult("Sosta","","",44.09,7.0)
        for (request in listOf(stop("a metà strada per dormire"),stop("a metà strada per un castello"))) {
            for (extra in listOf(120L, 400L)) {
                val result = SmartStopPlanner.searchAlongRoute(request,end,emptyList(),
                    route = { stops ->
                        if (stops.isEmpty()) baseline else SmartStopRoute(points, listOf(
                            SmartStopRoute.Leg(1,10000,900),SmartStopRoute.Leg(2,10000,900+extra)),20000,1800+extra)
                    },
                    lookup = { kind, _, _, reference ->
                        check(kind == request.kind && reference === baseline)
                        listOf(place)
                    })
                check(result.candidates.size == if (extra <= 300L) 1 else 0)
            }
        }
    }
}
