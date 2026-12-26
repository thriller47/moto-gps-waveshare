package com.motogps.android.ai

import com.motogps.android.routing.RoutePreferences
import com.motogps.android.routing.RouteStyle
import org.junit.Test

class C1062ShadowTest {
    private val pref=RoutePreferences(style=RouteStyle.TOURING, avoidTolls=true, curveLevel=2)
    private fun baseline(route:C7AndroidBridge.Proposal?=null, tourist:C7TouristSearch?=null,
                         profile:C7ProfileChange?=null, editor:ContextualRouteCommand?=null, refusal:Boolean=false) =
        C1062ShadowComparison.baseline(route,tourist,profile,editor,refusal,pref)
    private fun decide(text:String,edit:Boolean=false):Review106 =
        C1062.decide(text,edit,null,emptyList(),pref) {
            C7Runtime.routeProposal(it,{null},{_,_->true})
        }
    private fun compare(base:org.json.JSONObject,v:Review106,unresolved:Boolean=false) =
        C1062ShadowComparison.compare(base,C1062ShadowComparison.candidate(v),unresolved)

    @Test fun ordinaryRouteUsesSamePreferences() {
        val text="andiamo a torino passando da alba"
        val route=C7Runtime.routeProposal(text,{null},{_,_->true})
        check(compare(baseline(route),decide(text))=="equal")
        check(pref==RoutePreferences(style=RouteStyle.TOURING,avoidTolls=true,curveLevel=2))
    }
    @Test fun directSearchPreservesCatalogScopeAndLiteral() {
        val text="cerca un museo vicino a torino"
        check(compare(baseline(tourist=C7TouristSearch("museo","torino")),decide(text))=="equal")
        check(compare(baseline(tourist=C7TouristSearch("museo",null)),decide(text))=="poi_fields_diff")
        check(compare(baseline(tourist=C7TouristSearch("castello","torino")),decide(text))=="poi_fields_diff")
        val fuel=decide("cerca un distributore vicino a torino")
        check(compare(baseline(tourist=C7TouristSearch("fuel","torino")),fuel)=="poi_fields_diff")
        check(compare(baseline(tourist=C7TouristSearch("museo","torino")),decide(text),true)=="unresolved")
    }
    @Test fun clarifyDoesNotBecomeARealAction() {
        val base=baseline(route=C7AndroidBridge.Proposal.Clarify("test"))
        check(compare(base,Review106.Refuse("different_reason"))=="equal")
        check(compare(base,decide("cerca un museo vicino a torino"))=="candidate_accepts")
    }
    @Test fun profilesAndEditsAreSeparateTypes() {
        val profile="imposta profilo rapido"
        val p=checkNotNull(C7ProfilePolicy.parse(profile))
        check(compare(baseline(profile=p),decide(profile))=="equal")
        val text="salta la prossima tappa"
        check(compare(baseline(editor=C7Runtime.edit(text)),decide(text,true))=="equal")
        check(compare(baseline(refusal=true),Review106.Refuse("editor"))=="equal")
    }
    @Test fun exactLegacyGpsConflictIsCountedWithoutChangingDecision() {
        var count=0
        val result=C1062.lift("trova qualcosa vicino a dove sono",Review105.ServiceZone("fuel","torino")){count++}
        check(result is Review106.Zone && result.search.town==null && count==1)
        C1062.lift("trova qualcosa vicino a dove sono",Review105.ServiceZone("fuel","dove sono")){count++}
        check(count==1)
    }
}
