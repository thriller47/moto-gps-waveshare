package com.motogps.android.ai

import com.motogps.android.ai.C7AndroidBridge.Proposal
import com.motogps.android.viewmodel.PlaceSearchResult
import org.junit.Test

class C7NaturalCommandTest {
    private fun route(text: String, missing: String? = null) =
        C7Runtime.routeProposal(text, { q ->
            if(q == missing) null else PlaceSearchResult(q,"","",44.0,7.0)
        }) { _,_ -> false }

    @Test fun destinationOffsetsAreOriginal() {
        val text = "mi porti ad alassio passando per laigueglia"
        val p = route(text) as Proposal.Route
        check(p.intent.destination == "alassio" && p.intent.waypoints == listOf("laigueglia"))
        val direct = route("andiamo diretti a mondovì") as Proposal.Route
        check(direct.intent.destination == "mondovì")
        val spans = C7Parser.parse(text).querySpans
        check(spans.size == 2 && spans.all { text.substring(it.start,it.end) == it.text })
    }

    @Test fun checkEveryNamedStopAndKeepEarlierWaypoints() {
        val text = "vai a saluzzo passando da bra fermandoci a busca e poi a costigliole saluzzo"
        val p = route(text,"bra") as Proposal.Route
        check(p.intent.waypoints == listOf("bra","busca","costigliole saluzzo"))
        for (missing in listOf("busca","costigliole saluzzo"))
            check(route(text,missing) is Proposal.Clarify)
        check(route("andiamo a ivrea fermandoci a biella e a") is Proposal.Clarify)
        check(route("andiamo a ivrea fermandoci a biella e a biella") is Proposal.Clarify)
    }

    @Test fun preserveSearchScope() {
        val nearby = (route("un distributore in zona") as Proposal.Route).intent
        check(nearby.poiCategory == "fuel" && nearby.destination == null)
        val named = (route("mi cerchi un hotel vicino al teatro regio") as Proposal.Route).intent
        check(named.poiCategory == "hotel" && named.nearbyNamedAnchor && named.destination == "teatro regio")
        check(route("mi trovi una trattoria a fossano oppure a bra") is Proposal.Clarify)
    }

    @Test fun changesNeedAnEditorAndUnambiguousTargets() {
        check(C7Runtime.edit("sposta in alto la quarta tappa")==ContextualRouteCommand.Move(4,-1))
        check(C7Runtime.edit("sposta la terza tappa più giù")==ContextualRouteCommand.Move(3,1))
        check(route("metti trento come tappa") is Proposal.Clarify)
        val cmd = C7Runtime.edit("metti trento come tappa") as ContextualRouteCommand.FindPlace
        check(!cmd.replaceDestination && cmd.query=="trento")
        for (text in listOf("togli la tappa di alba e di bra","sposta in alto la seconda tappa in basso",
            "elimina la fermata numero 52","togli la tappa di tre","sposta la terza tappa"))
            check(runCatching { C7Runtime.edit(text) }.isFailure) { text }
    }
}
