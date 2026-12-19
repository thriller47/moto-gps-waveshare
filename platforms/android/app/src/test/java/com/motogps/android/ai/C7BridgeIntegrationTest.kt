package com.motogps.android.ai
import org.junit.Test

class C7BridgeIntegrationTest {
    @Test fun contract(){
    val b=C7AndroidBridge
    val p=b.proposal("portami a cuneo passando da alba senza autostrada",false) as C7AndroidBridge.Proposal.Route
    check(p.intent.destination=="cuneo"&&p.intent.waypoints==listOf("alba")&&p.intent.avoidHighways)
    val x=b.proposal("andiamo a cuneo fermandoci per un caffe tra 20 minuti massimo 6 minuti e 4 km",false) as C7AndroidBridge.Proposal.RouteWithStop
    check(x.baseIntent.destination=="cuneo"&&x.baseIntent.poiCategory==null)
    check(x.pendingStop==C7AndroidBridge.StopSpec("coffee","time",20,6,4,listOf("km","minutes"),null))
    val y=b.proposal("andiamo a cuneo fermandoci per un caffe a fossano",false) as C7AndroidBridge.Proposal.RouteWithStop
    check(y.pendingStop.location=="fossano"&&y.baseIntent.poiStopLocation==null)
    val z=b.proposal("giro ad anello di 100 km",false) as C7AndroidBridge.Proposal.Route
    check(z.intent.targetDistanceKm==100&&z.intent.maxDurationMin==null)
    val q=b.proposal("cerca una trattoria a fossano",false) as C7AndroidBridge.Proposal.Route
    check(q.intent.poiCategory=="restaurant"&&q.intent.destination=="fossano")
    check(b.proposal("torre pellice",false) is C7AndroidBridge.Proposal.BareLocality)
    check(b.proposal("aggiungi una sosta per un caffè tra 20 minuti",false) is C7AndroidBridge.Proposal.Clarify)
    val stop=b.proposal("aggiungi una sosta per un caffè tra 20 minuti",true) as C7AndroidBridge.Proposal.EditStop
    check(stop.request.value==20&&stop.request.maxExtraMinutes==10)
    val edit=b.proposal("cambia la destinazione in alba",true) as C7AndroidBridge.Proposal.EditPlace
    check(edit.query=="alba"&&edit.replaceDestination)
    check(b.proposal("andiamo a cuneo oppure ad alba",false) is C7AndroidBridge.Proposal.Clarify)
}

}
