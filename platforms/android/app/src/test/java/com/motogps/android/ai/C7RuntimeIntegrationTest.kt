package com.motogps.android.ai
import com.motogps.android.viewmodel.*
import org.junit.Test

class C7RuntimeIntegrationTest {
    @Test fun contract() {
    fun proposal(text:String, editable:Boolean=false) = C7AndroidBridge.proposal(C7Runtime.normalizedInput(text),editable)
    fun req(text:String):SmartStopRequest = C7Runtime.stop((proposal(text) as C7AndroidBridge.Proposal.RouteWithStop).pendingStop)
    val halfway = req("Andiamo a Cuneo fermandoci a metà strada per un caffè")
    check(halfway == SmartStopRequest(SmartStopKind.COFFEE,SmartStopWhen.HALF,0,5,2))
    val timed = req("andiamo a cuneo fermandoci per un caffe tra 20 minuti massimo 6 minuti e 4 km")
    check(timed == SmartStopRequest(SmartStopKind.COFFEE,SmartStopWhen.TIME,20,6,4))
    check(!C7Runtime.satisfied(timed, emptyList()))
    check(C7Runtime.satisfied(null, emptyList()))
    val p = PlaceSearchResult("bar","","",44.0,7.0)
    check(!C7Runtime.satisfied(timed,listOf(p)))
    check(!C7Runtime.satisfied(timed,listOf(p.copy(smartStopRequest=halfway))))
    check(C7Runtime.satisfied(timed,listOf(p.copy(smartStopRequest=timed))))
    check(!C7Runtime.satisfied(timed,emptyList()))
    check(runCatching { req("andiamo a cuneo fermandoci per un caffe a fossano") }.isFailure)
    check(proposal("andiamo a cuneo fermandoci per un caffe tra -20 minuti") is C7AndroidBridge.Proposal.Clarify)
    check(proposal("andiamo a cuneo fermandoci per un caffe tra 2,5 minuti") is C7AndroidBridge.Proposal.Clarify)
    check(proposal("andiamo a cuneo oppure ad alba") is C7AndroidBridge.Proposal.Clarify)
    check(C7Runtime.contextual(proposal("aggiungi una sosta per un caffè tra 20 minuti",true)) ==
        ContextualRouteCommand.FindStop(SmartStopRequest(SmartStopKind.COFFEE,SmartStopWhen.TIME,20,5,2)))
    check(runCatching { C7Runtime.contextual(proposal("andiamo a cuneo",true)) }.isFailure)
    check(proposal("torre pellice") is C7AndroidBridge.Proposal.BareLocality)
}

}
