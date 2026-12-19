package com.motogps.android.ai
import com.motogps.android.routing.*
import com.motogps.android.viewmodel.*

import org.junit.Test

class C7ProfileIntegrationTest {
    @Test fun contract() {
    fun proposal(text:String)=C7AndroidBridge.proposal(C7Runtime.normalizedInput(text),false)
    val default=RoutePreferences(RouteStyle.TOURING,true,true,true,2)
    val simple=proposal("andiamo a cuneo") as C7AndroidBridge.Proposal.Route
    check(C7ProfilePolicy.forRoute(default,simple.intent,simple.explicitPreferences)==default)
    val allowed=proposal("andiamo a cuneo usando l autostrada") as C7AndroidBridge.Proposal.Route
    check(C7ProfilePolicy.forRoute(default,allowed.intent,allowed.explicitPreferences)==default.copy(avoidHighways=false))
    val combined=proposal("andiamo a cuneo evitando autostrade, fermandoci a metà strada per un distributore") as C7AndroidBridge.Proposal.RouteWithStop
    check(combined.baseIntent.destination=="cuneo" && combined.explicitPreferences==setOf("avoid_highways"))
    check(C7Runtime.stop(combined.pendingStop)==SmartStopRequest(SmartStopKind.FUEL,SmartStopWhen.HALF,0,5,2))
    check(C7ProfilePolicy.forRoute(default.copy(avoidHighways=false),combined.baseIntent,combined.explicitPreferences)==default)
    val meal=proposal("andiamo ad alba fermandoci a metà strada per mangiare qualcosa") as C7AndroidBridge.Proposal.RouteWithStop
    check(C7Runtime.stop(meal.pendingStop)==SmartStopRequest(SmartStopKind.FOOD,SmartStopWhen.HALF,0,5,2))
    check(C7ProfilePolicy.parse("imposta profilo touring")?.applyTo(RoutePreferences())?.style==RouteStyle.TOURING)
    check(C7ProfilePolicy.parse("imposta il percorso più rapido")?.applyTo(default)?.style==RouteStyle.FASTEST)
    check(C7ProfilePolicy.parse("da ora evita le autostrade")?.applyTo(RoutePreferences())?.avoidHighways==true)
    check(C7ProfilePolicy.parse("da ora consenti autostrade")?.applyTo(default)?.avoidHighways==false)
    check(C7ProfilePolicy.parse("andiamo a cuneo evitando autostrade")==null)
    check(C7ProfilePolicy.parse("non impostare profilo touring")==null)
    check(default.style==RouteStyle.TOURING && default.avoidHighways)
    check(C7ProfilePolicy.forRoute(RoutePreferences(RouteStyle.SHORTEST),combined.baseIntent,combined.explicitPreferences).style==RouteStyle.SECONDARY)
    check(proposal("andiamo a cuneo evitando autostrade fermandoci per un caffe consentendo autostrade") is C7AndroidBridge.Proposal.Clarify)
    check(proposal("andiamo a cuneo fermandoci per mangiare qualcosa tra 2,5 minuti") is C7AndroidBridge.Proposal.Clarify)
}

}
