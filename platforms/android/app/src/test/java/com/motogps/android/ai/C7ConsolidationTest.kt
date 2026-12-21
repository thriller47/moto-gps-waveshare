package com.motogps.android.ai

import com.motogps.android.ai.C7AndroidBridge.Proposal
import com.motogps.android.viewmodel.*
import kotlinx.coroutines.runBlocking
import org.junit.Test

class C7ConsolidationTest {
    private fun place(name: String, lat: Double = 44.4) = PlaceSearchResult(name,"","",lat,7.0)
    private fun parse(text: String) = C7AndroidBridge.proposal(C7Runtime.normalizedInput(text),false)

    @Test fun clausesAndNames() {
        val x = parse("Portami a Imperia, facendo una pausa per pranzo tra 24 km") as Proposal.RouteWithStop
        check(x.baseIntent.destination == "imperia")
        check(C7Runtime.stop(x.pendingStop) == SmartStopRequest(SmartStopKind.FOOD,SmartStopWhen.DISTANCE,24,5,2))
        check(parse("vai a torino con una pausa") is Proposal.Clarify)
        check(parse("portami a asti con una pausa per un caffè tra 0 km") is Proposal.Clarify)
        check((parse("vai a la spezia") as Proposal.Route).intent.destination == "la spezia")
        check((parse("portami fino alla stazione di bra") as Proposal.Route).intent.destination == "stazione di bra")
        check((parse("dove posso mangiare in zona") as Proposal.Route).intent.poiCategory == "restaurant")
        check(parse("passiamo da ivrea per andare a biella oppure vercelli") is Proposal.Clarify)
        val route = parse("passiamo per racconigi per andare a carmagnola senza autostrada") as Proposal.Route
        check(route.intent.waypoints == listOf("racconigi") && route.intent.avoidHighways)
    }

    @Test fun localityAndStreetConflict() {
        fun proposal(text:String, road:Boolean=false) = C7Runtime.routeProposal(text,
            { if (it=="incerta") null else place(it) }, { _,_ -> road })
        check(proposal("vai a asti via roma",true) is Proposal.Clarify)
        check(proposal("vai a alba via incerta") is Proposal.Clarify)
        check((proposal("portami a cuneo via roma 8") as Proposal.Route).intent.destination=="cuneo via roma 8")
        check((proposal("vai in via milano a torino") as Proposal.Route).intent.waypoints.isEmpty())
        val combined=proposal("andiamo a ormea via ceva con una pausa per benzina a metà percorso") as Proposal.RouteWithStop
        check(combined.baseIntent.destination=="ormea" && combined.baseIntent.waypoints==listOf("ceva"))
        check(combined.pendingStop.category=="fuel" && combined.pendingStop.timing=="half")
        val stop=(parse("andiamo a bra fermandoci per fare rifornimento a sommariva") as Proposal.RouteWithStop).pendingStop
        check(runCatching { C7Runtime.stop(stop) { null } }.isFailure)
        check(runCatching { C7Runtime.stop(stop) { place(it,Double.NaN) } }.isFailure)
        check(C7Runtime.stop(stop) { place(it) }.anchor?.name=="sommariva")
        check(parse("vai a bra fermandoci per benzina a narzole massimo 2 km") is Proposal.Clarify)
    }

    @Test fun explicitEditsOnly() {
        val remove=C7Runtime.edit("togli la terza sosta") as ContextualRouteCommand.Remove
        check(ContextualNlu.resolve(remove.selector,listOf(place("uno"),place("due")),1)==1)
        check(runCatching { ContextualNlu.resolve(remove.selector,listOf(place("uno")),3) }.isFailure)
        val byName=C7Runtime.edit("rimuovi la tappa a siena") as ContextualRouteCommand.Remove
        check(runCatching { ContextualNlu.resolve(byName.selector,List(2){place("siena")},0) }.isFailure)
        check(C7Runtime.edit("sposta tappa 2 giù")==ContextualRouteCommand.Move(2,1))
        listOf("sposta tappa 0 su","salta la prossima fermata","sposta la seconda tappa giù",
            "elimina la sosta a uno","togli la seconda tappa e vai a pisa","rimuovi tappa 2 poi tappa 3").forEach {
            check(runCatching { C7Runtime.edit(it) }.isFailure) { it }
        }
        check(parse("togli la terza sosta") is Proposal.Clarify)
    }

    @Test fun namedStopOnLongRoute() = runBlocking {
        val centre=StopAnchor("centro",44.4,7.0)
        val request=SmartStopRequest(SmartStopKind.FUEL,SmartStopWhen.LOCATION,0,5,2,centre)
        val dest=place("dest",44.6)
        val near=place("vicino")
        val far=place("fuori",44.42)
        val origin=44.0 to 7.0
        val end=44.6 to 7.0
        val base=SmartStopRoute(listOf(origin,centre.point,end),listOf(SmartStopRoute.Leg(1,45000,2700),SmartStopRoute.Leg(2,22000,1300)),67000,4000)
        fun via(lat:Double=44.4, metres:Long=500, seconds:Long=60) = SmartStopRoute(
            listOf(origin,lat to 7.0,end),listOf(SmartStopRoute.Leg(1,45000,2700),
            SmartStopRoute.Leg(2,22000+metres,1300+seconds)),67000+metres,4000+seconds)
        var calls=0
        val result=SmartStopPlanner.search(request,dest,emptyList(),route={
            if(it==listOf(centre.waypoint())) base else { check(it==listOf(near)); via() }
        },lookup={ kind,point,radius ->
            calls++
            check(kind==SmartStopKind.FUEL && point==centre.point && radius==1)
            listOf(far,near)
        })
        check(calls==1 && result.candidates.single().place==near)
        check(SmartStopBudget.evaluate(request,base,via(metres=2001),0,near)==null)
        check(SmartStopBudget.evaluate(request,base,via(seconds=301),0,near)==null)
        check(SmartStopBudget.evaluate(request,base,via(44.446),0,place("bordo",44.444))==null)
        check(SmartStopBudget.evaluate(request,base,via(44.42),0,far)!=null)
        check(runCatching { request.copy(anchor=null).validate() }.isFailure)
        check(runCatching { request.copy(timing=SmartStopWhen.SOON).validate() }.isFailure)
    }

    @Test fun namedStopExpandsAndRechecks() = runBlocking {
        val anchor = StopAnchor("centro",44.0,7.0)
        val town = anchor.waypoint()
        val req = SmartStopRequest(SmartStopKind.COFFEE,SmartStopWhen.LOCATION,0,5,2,anchor)
        val dest = place("fine",44.5)
        val poi = place("bar",44.037)
        val bad = place("deviazione",44.003)
        val mid = place("ristoro",44.02)
        val outside = place("lontano",44.06)
        val radii = mutableListOf<Int>()
        fun route(stops:List<PlaceSearchResult>): SmartStopRoute {
            val p = stops.single()
            val extra = when (p.name) {
                town.name -> 0L
                poi.name -> 1700L
                bad.name, mid.name -> 2600L
                else -> error("Fuori raggio")
            }
            return SmartStopRoute(listOf(43.8 to 7.0,p.latitude to p.longitude,44.5 to 7.0),
                listOf(SmartStopRoute.Leg(1,25000+extra,1500),SmartStopRoute.Leg(2,55000,3600)),
                80000+extra,5100)
        }
        val result = SmartStopPlanner.search(req,dest,emptyList(),{route(it)},{_,_,radius ->
            radii.add(radius)
            listOf(outside,bad,mid,poi)
        })
        check(radii==listOf(1,3,5) && result.tested==3 && result.centreOnly==null)
        val selected = result.candidates.single()
        check(selected.place==poi && selected.extraDistanceM==1700L)
        val calls=mutableListOf<List<PlaceSearchResult>>()
        val chosen=poi.copy(smartStopRequest=req)
        SmartStopBudget.verified(listOf(chosen),{calls.add(it);route(it)},{r,n -> check(r.legs.size==n);r})
        check(calls==listOf(listOf(chosen),listOf(town)))
        val empty=SmartStopPlanner.search(req,dest,emptyList(),{route(it)},{_,_,_->emptyList()})
        check(empty.candidates.isEmpty() && empty.centreOnly?.place==town && empty.radiusKm==5)
        check(!C7Runtime.satisfied(req,listOf(town)))
    }

    @Test fun exactSettlementTiers() {
        fun row(name:String,kind:String,lat:Double,lon:Double) =
            PhotonOfflineRanking.Candidate(name,"","","","","",kind,0.0,lat,lon)
        fun select(vararg rows:PhotonOfflineRanking.Candidate) =
            PhotonOfflineRanking.uniqueSettlement(PhotonOfflineRanking.normalize(rows.first().name),rows.toList())
        val d=row("Demonte","city",44.3243071,7.3033518)
        val g=row("Gaiola","city",44.332868,7.4060004)
        val m=row("La Morra","city",44.651962,7.936133)
        val other=row("Demonte","locality",46.0730726,11.4236645)
        val a=row("La Morra","locality",42.0490875,12.8047453)
        val b=row("La Morra","locality",41.9504263,13.1570935)
        check(select(other,d)==d && select(g)==g && select(a,m,b)==m)
        check(select(m,a,b)==m && select(a,b)==null && select(a)==a)
        check(select(other.copy(kind="town"),d)==null)
        check(select(g.copy(kind="street"))==null)
        check(select(g,g.copy(lat=Double.NaN))==g)
        check(select(g.copy(kind="hamlet"),g)==g)
    }

    @Test fun realStopArticleAlternatives() {
        val first = "andiamo a Barolo fermandoci alla Morra per un caffe"
        val second = "andiamo a Barolo fermandoci a La Morra per un caffe"
        fun choose(vararg texts: String) = C7SpeechHypotheses.select(texts.toList())
        val choice = choose(first,second)
        check(choice.text == second && choice.reason == "alternate_stop_article")
        val route = parse(choice.text) as Proposal.RouteWithStop
        check(route.baseIntent.destination == "barolo")
        check(route.pendingStop.location == "la morra" && route.pendingStop.category == "coffee")
        check(runCatching { C7Runtime.stop(route.pendingStop) { null } }.isFailure)
        check(choose(first).text == first)
        check(choose(second,first).text == second)
        check(choose(first,second.replace("Barolo","Bra")).text == first)
        check(choose(first,second.replace("Morra","Spezia")).text == first)
        check(choose(first,second.replace("caffe","pranzo")).text == first)
        check(choose(first,second,second.replace("Morra","Spezia")).text == first)
        check(C7SpeechHypotheses.select(listOf(first,second),true).text == first)
        val other = "portami a pisa fermandoci per benzina a la spezia"
        check(choose(other.replace("a la spezia","alla spezia"),other).text==other)
        val plural = "andiamo a bari fermandoci a le castella per pranzo"
        check(choose(plural.replace("a le castella","alle castella"),plural).text==plural)
        val bad = first.replace("caffe","hotel")
        check(choose(bad,second.replace("caffe","hotel")).text == bad)
    }

    @Test fun unresolvedGerundNeverBecomesDestination() {
        val primary = "andiamo a Barolo formandoci a Dogliani per un caffè"
        val valid = "andiamo a Barolo fermandoci a Dogliani per un caffè"
        fun choose(vararg texts: String) = C7SpeechHypotheses.select(texts.toList())
        for (text in listOf(primary, primary.replace("caffè","caffe"),
            "portami a asti affermandoci a canale per mangiare qualcosa",
            "andiamo a imperia formandoci per fare benzina a ormea",
            "andiamo a savona formandoci alla stazione per un espresso",
            "andiamo a saluzzo passando da bra formandoci a busca per pranzo",
            "andiamo a verona formandoci a vicenza per una merenda")) {
            val p = parse(choose(text).text)
            check(p is Proposal.Clarify && p.reason=="unresolved_stop_clause") { text }
        }
        val selected = choose(primary,valid)
        check(selected.reason=="alternate_stop" && selected.text==valid)
        val route=parse(selected.text) as Proposal.RouteWithStop
        check(route.baseIntent.destination=="barolo" && route.pendingStop.location=="dogliani")
        check(route.pendingStop.category=="coffee")
        check(choose(primary,valid.replace("Dogliani","Monforte")).text==primary)
        check(choose(primary,valid.replace("Barolo","Bra")).text==primary)
        check(choose(primary,valid.replace("caffè","pranzo")).text==primary)
        check(choose(primary,valid,valid.replace("Dogliani","Bra")).text==primary)
        check(parse("andiamo a barolo con una sosta a dogliani per un caffè") is Proposal.RouteWithStop)
        check(parse("portami in via del caffè a torino") is Proposal.Route)
    }
}
