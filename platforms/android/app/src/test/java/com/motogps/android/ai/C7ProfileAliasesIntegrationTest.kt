package com.motogps.android.ai

import com.motogps.android.routing.*

import org.junit.Test

class C7ProfileAliasesIntegrationTest {
    @Test fun contract() {
    val accepted = mapOf(
        "imposta profilo rapido" to RouteStyle.FASTEST,
        "imposta profilo breve" to RouteStyle.SHORTEST,
        "imposta il percorso rapido" to RouteStyle.FASTEST,
        "imposta percorso breve" to RouteStyle.SHORTEST,
        "seleziona rapido" to RouteStyle.FASTEST,
        "usa come predefinito breve" to RouteStyle.SHORTEST,
        "imposta il percorso più rapido" to RouteStyle.FASTEST,
        "imposta il percorso piu breve" to RouteStyle.SHORTEST,
        "imposta profilo touring" to RouteStyle.TOURING,
        "imposta profilo panoramico" to RouteStyle.PANORAMIC,
        "imposta profilo strade secondarie" to RouteStyle.SECONDARY
    )
    accepted.forEach { (text, style) -> check(C7ProfilePolicy.parse(text)?.style == style) { text } }
    listOf("rapido","breve","non impostare profilo rapido","imposta profilo rapido e breve",
        "andiamo a cuneo rapido","imposta profilo breve poi andiamo ad alba").forEach {
        check(C7ProfilePolicy.parse(it) == null) { it }
    }
    check(C7ProfilePolicy.label(RouteStyle.FASTEST) == "Rapido")
    check(C7ProfilePolicy.label(RouteStyle.SHORTEST) == "Breve")
    val base = RoutePreferences(RouteStyle.TOURING, avoidHighways=false, avoidTolls=true, avoidFerries=true, curveLevel=2)
    check(C7ProfilePolicy.parse("imposta profilo rapido")?.applyTo(base) == base.copy(style=RouteStyle.FASTEST))
    check(C7ProfilePolicy.parse("imposta profilo breve")?.applyTo(base) == base.copy(style=RouteStyle.SHORTEST))
}

}
