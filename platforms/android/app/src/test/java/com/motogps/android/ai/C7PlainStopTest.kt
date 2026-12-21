package com.motogps.android.ai

import com.motogps.android.viewmodel.PlaceSearchResult
import org.junit.Test

class C7PlainStopTest {
    private fun propose(text:String, unique:Boolean=true) =
        C7Runtime.routeProposal(text, { q ->
            if(unique) PlaceSearchResult(q,"","",44.4,7.0) else null
        }) { _,_ -> false }

    @Test fun waypointWithoutPurpose() {
        for ((tail,name) in listOf("fermandoci a fossano" to "fossano",
            "facendo una sosta ad alba" to "alba", "e fermiamoci a demonte" to "demonte",
            "con una pausa a mondovì" to "mondovì", "fermandoci a borgo san dalmazzo" to "borgo san dalmazzo")) {
            val p=propose("andiamo a torino $tail")
            check(p is C7AndroidBridge.Proposal.Route && p.intent.destination=="torino" &&
                p.intent.waypoints==listOf(name)) { "$tail -> $p" }
        }
    }

    @Test fun orderedWaypointsAndPreferences() {
        val p=propose("andiamo a torino passando da cuneo senza autostrada fermandoci a fossano")
        check(p is C7AndroidBridge.Proposal.Route && p.intent.avoidHighways &&
            p.intent.waypoints==listOf("cuneo","fossano")) { p }
    }

    @Test fun purposeKeepsSmartStop() {
        for (tail in listOf("per un caffè a fossano","a fossano per un caffè","a metà strada per un caffè")) {
            val p=propose("andiamo a torino fermandoci $tail")
            check(p is C7AndroidBridge.Proposal.RouteWithStop && p.baseIntent.waypoints.isEmpty()) { p }
        }
    }

    @Test fun refuseIncompleteOrAmbiguousRequests() {
        for(tail in listOf("a","per a fossano","a metà strada","a fossano per","a torino",
            "a fare benzina","a fossano o alba","a fossano tra dieci minuti","a fossano per qualcosa")) {
            val p=propose("andiamo a torino fermandoci $tail")
            check(p is C7AndroidBridge.Proposal.Clarify) { "$tail -> $p" }
        }
        check(propose("andiamo a torino fermandoci a fossano",false) is C7AndroidBridge.Proposal.Clarify)
        check(propose("fermiamoci a fossano") !is C7AndroidBridge.Proposal.Route)
    }
}
