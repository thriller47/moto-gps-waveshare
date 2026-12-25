package com.motogps.android.ai

import com.motogps.android.viewmodel.*
import org.junit.Test

class C942Test {
    @Test fun zones() {
        val samples = listOf(
            "Cerca una spiaggia a Savona." to "spiagge",
            "trova le spiagge vicino a Genova" to "spiagge",
            "cerca un castello vicino ad Alba" to "castello",
            "trova delle terme vicino a me" to "terme",
            "cerca un lago in zona" to "lago",
            "cerca un museo a Torino" to "museo",
            "trova dei giardini a Merano" to "giardino",
            "cerca punti panoramici a Roma" to "belvedere"
        )
        for ((s, id) in samples) check(C7TouristSearch.parse(s)?.category == id && RoadDnaCategories.get(id).id == id)
        check(C7TouristSearch.parse(samples.first().first)?.town == "savona")
        check(C7TouristSearch.parse(samples[4].first)?.town == null)
        for (s in listOf("non cercare spiagge a Genova", "cerca una spiaggia a Savona e poi Alba",
            "andiamo a Savona fermandoci per una spiaggia", "cerca un lago a", "cerca un bar a Como",
            "cerca un museo a Torino 2", "cerca un castello a Torino senza autostrada"))
            check(C7TouristSearch.parse(s) == null)
    }

    @Test fun weatherAndPresets() {
        fun route(s: String) = (C7Runtime.routeProposal(s,{null}) { _,_->false } as C7AndroidBridge.Proposal.Route).intent
        val loop = route("Voglio fare un giro ad anello con tante curve di massimo 2 ore senza autostrada")
        check(loop.isRoundTrip && loop.maxDurationMin == 120 && loop.avoidHighways && loop.curvyLevel == CurvyLevel.HIGH)
        val sun = route("Giro ad anello di 2 ore con belle curve dove non piove e senza vento forte")
        check(sun.isRoundTrip && sun.maxDurationMin == 120 && sun.avoidBadWeather && sun.curvyLevel == CurvyLevel.HIGH)
        val pass = route("Portami al Passo dello Stelvio evitando autostrade, strade molto guidate")
        check(pass.destination == "passo dello stelvio" && pass.avoidHighways && pass.curvyLevel == CurvyLevel.HIGH)
        for (s in listOf("con bel tempo", "dove c’è bel tempo", "senza pioggia", "evitando il maltempo")) {
            val r = route("andiamo a Cuneo $s")
            check(r.avoidBadWeather && r.destination == "cuneo")
        }
        check(!route("portami a Cuneo").avoidBadWeather)
        check(C7Runtime.routeProposal("andiamo dove c'è bel tempo", {null}) { _,_->false } !is C7AndroidBridge.Proposal.Route)
    }

    @Test fun providers() {
        check(RoadDnaOfflineFilter.categoryMatches("spiagge","spiaggia"))
        check(!RoadDnaOfflineFilter.categoryMatches("lago","cascata"))
        check(RoadDnaOnline.zoneBody(44.3,8.4,5,"spiagge").getJSONArray("categories").getString(0) == "beach")
        check("kinds=beaches" in RoadDnaOnline.tripRadiusUrl(44.3,8.4,"test",categoryId="spiagge"))
        val geo = RoadDnaOnlinePoi("Lido","beach",10,"Geoapify",44.3,8.4)
        val trip = geo.copy(source="OpenTripMap",category="sand_beaches",xid="1")
        check(RoadDnaCategories.matches("spiagge",trip))
        check(!RoadDnaCategories.matches("castello",geo))
        check(!RoadDnaCategories.matches("lago",geo.copy(category="natural.water.inland")))
        val result = RoadDnaOnline.mergeZone(RoadDnaOnlineResult(listOf(geo),false,""),
            listOf(trip,trip.copy(latitude=44.31,xid="2")), "spiagge")
        check(result.places.size == 2 && geo in result.places && result.partial)
        check(RoadDnaOnline.mergeZone(null,listOf(trip),"spiagge").places.single() == trip)
    }
}
