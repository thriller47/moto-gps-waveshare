package com.motogps.android.ai

import com.motogps.android.routing.*
import org.junit.Test

class C93VoiceTest {
    private fun parse(s: String) = C7Runtime.routeProposal(s, { null }) { _, _ -> false }

    @Test fun spokenAddressesAndPlaces() {
        for ((text, expected) in listOf(
            "Portami a Saint-Rhémy-en-Bosses." to "saint rhémy en bosses",
            "andiamo all’Aquila" to "l aquila",
            "portami in corso Italia al civico 23 a Savona" to "corso italia 23 a savona",
            "vai in via Verdi, numero 6 a Novara." to "via verdi 6 a novara"
        )) check((parse(text) as C7AndroidBridge.Proposal.Route).intent.destination == expected)
        val trip = parse("Andiamo a Pinerolo, passando prima da Saluzzo e poi da Busca.") as C7AndroidBridge.Proposal.Route
        check(trip.intent.waypoints == listOf("saluzzo","busca"))
        check(C7ProfilePolicy.parse("usa il profilo breve.")?.style == RouteStyle.SHORTEST)
        val base = RoutePreferences(style=RouteStyle.TOURING)
        check(C7ProfilePolicy.parse("da oggi evita le autostrade")?.applyTo(base) == base.copy(avoidHighways=true))
    }

    @Test fun keepAmbiguityBlocked() {
        for (text in listOf("portami in via Verdi civico", "portami in via Verdi numero 5 7",
            "portami in via Verdi 4-6", "andiamo a Busca evitando.", "non andiamo a Busca.",
            "portami a Busca. Vai a Bra", "andiamo a Busca passando da", "portami a Busca 1,5"))
            check(parse(text) is C7AndroidBridge.Proposal.Clarify) { text }
        check(C7ProfilePolicy.parse("non usare il profilo breve") == null)
        check("evitare" in C7Runtime.clarification("vai a Busca evitando.", "query_contains_residual_command"))
    }
}
