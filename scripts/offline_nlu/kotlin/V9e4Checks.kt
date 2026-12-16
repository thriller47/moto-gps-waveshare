package com.motogps.android.ai

/** Policy contrast tests; injected model outputs, NOT additional training or neural accuracy cases. */
fun main() {
    val state = V9RouteState(true, listOf("Alba", "Bra"), 0, "Torino")
    val idle = V9RouteState(false)
    var count = 0
    fun gate(text: String, intent: String, vararg spans: Pair<String, String>, prefs: Set<String> = emptySet(),
             routeState: V9RouteState = if (intent in setOf("NEW_ROUTE", "ROUND_TRIP")) idle else state): V9Decision {
        val slots = spans.map { (role, value) ->
            val start = text.indexOf(value); check(start >= 0)
            V9Slot(role, start, start + value.length, value)
        }.sortedBy { it.start }
        count++
        return V9Guard.check(V9Input(text, intent, slots, prefs), routeState)
    }
    fun preview(d: V9Decision) = check(d.disposition == V9Disposition.PREVIEW) { d.toString() }
    fun clarify(d: V9Decision) = check(d.disposition == V9Disposition.CLARIFY) { d.toString() }
    fun veto(d: V9Decision) = check(d.disposition == V9Disposition.NO_ACTION && d.reason == "explicit_edit_veto" &&
        d.pendingIndex == null && d.quantities.isEmpty() && d.preferences.isEmpty()) { d.toString() }
    fun quantity(d: V9Decision, key: String, value: Int) {
        preview(d); check(d.quantities == mapOf(key to value)) { d.toString() }
    }
    // Negative and positive commands differ by meaningful wording, not by state.
    veto(gate("La prossima fermata la facciamo, non saltarla", "REMOVE_NEXT"))
    veto(gate("Non saltare la prossima tappa", "REMOVE_NEXT"))
    veto(gate("Non la saltare", "REMOVE_NEXT"))
    veto(gate("Non devi saltare la fermata", "REMOVE_NEXT"))
    veto(gate("Non cancellare Alba", "REMOVE_STOP", "STOP_NAME" to "Alba"))
    veto(gate("Non spostare la seconda tappa", "MOVE_UP", "STOP_NUMBER" to "seconda"))
    veto(gate("Non aggiungere Alba", "ADD_PLACE", "WAYPOINT" to "Alba"))
    check(gate("Salta la prossima tappa", "REMOVE_NEXT").pendingIndex == 0)
    check(gate("Togli Alba", "REMOVE_STOP", "STOP_NAME" to "Alba").pendingIndex == 0)
    clarify(gate("Non saltare la prima, salta quella dopo", "REMOVE_NEXT"))
    clarify(gate("Non saltarla, metti la seconda prima", "REMOVE_NEXT"))
    clarify(gate("Forse non saltarla", "REMOVE_NEXT"))
    clarify(gate("Togli quella fermata, non so il nome", "REMOVE_STOP"))
    preview(gate("Non arriviamo più a Torino, sostituisci la meta con Alba", "REPLACE_DESTINATION", "PREVIOUS_PLACE" to "Torino", "DESTINATION" to "Alba"))
    clarify(gate("Salta la prossima", "REMOVE_NEXT", routeState = idle))
    // Round-trip target vs detour budget. No role repair outside explicit loop syntax.
    quantity(gate("Mi organizzi un anello di 75 km", "ROUND_TRIP", "MAX_EXTRA_DISTANCE" to "75 km"), "TARGET_DISTANCE_KM", 75)
    quantity(gate("Fammi un giro da ottanta chilometri", "ROUND_TRIP", "MAX_EXTRA_DISTANCE" to "ottanta chilometri"), "TARGET_DISTANCE_KM", 80)
    quantity(gate("Giro ad anello di 75km", "ROUND_TRIP", "DURATION" to "75km"), "TARGET_DISTANCE_KM", 75)
    quantity(gate("Fammi un giro di 30 km", "ROUND_TRIP", "DURATION" to "30 km"), "TARGET_DISTANCE_KM", 30)
    quantity(gate("Fammi un giro di 300 km", "ROUND_TRIP", "DURATION" to "300 km"), "TARGET_DISTANCE_KM", 300)
    quantity(gate("Facciamo un giro di un'ora e venti minuti", "ROUND_TRIP", "DURATION" to "un'ora e venti minuti"), "TARGET_DURATION_MIN", 80)
    quantity(gate("Un giro di due ore", "ROUND_TRIP", "DURATION" to "due ore"), "TARGET_DURATION_MIN", 120)
    clarify(gate("Un anello di 29 km", "ROUND_TRIP", "MAX_EXTRA_DISTANCE" to "29 km"))
    clarify(gate("Un anello di 301 km", "ROUND_TRIP", "DURATION" to "301 km"))
    clarify(gate("Un anello di 0 minuti", "ROUND_TRIP", "DURATION" to "0 minuti"))
    clarify(gate("Un anello di 25 ore", "ROUND_TRIP", "DURATION" to "25 ore"))
    clarify(gate("Un anello di 75,5 km", "ROUND_TRIP", "DURATION" to "5 km"))
    clarify(gate("Un anello di -75 km", "ROUND_TRIP", "MAX_EXTRA_DISTANCE" to "75 km"))
    clarify(gate("Un anello di 75 km e due ore", "ROUND_TRIP", "MAX_EXTRA_DISTANCE" to "75 km"))
    clarify(gate("Un anello di 75 km e due ore", "ROUND_TRIP", "DURATION" to "75 km e due ore"))
    clarify(gate("Un giro di due ore e 75 km", "ROUND_TRIP", "DURATION" to "due ore", "MAX_EXTRA_DISTANCE" to "75 km"))
    clarify(gate("Un giro di 75 km extra", "ROUND_TRIP", "MAX_EXTRA_DISTANCE" to "75 km"))
    clarify(gate("Un giro di 75 km extra", "ROUND_TRIP", "DURATION" to "75 km"))
    clarify(gate("Un giro con deviazione di 75 km", "ROUND_TRIP", "MAX_EXTRA_DISTANCE" to "75 km"))
    clarify(gate("Un giro di 75 km", "ROUND_TRIP"))
    clarify(gate("Un giro di un quarto d'ora", "ROUND_TRIP"))
    clarify(gate("Un giro di meno di 75 km", "ROUND_TRIP", "DURATION" to "75 km"))
    clarify(gate("Vai a Bra con 75 km", "NEW_ROUTE", "DESTINATION" to "Bra", "DURATION" to "75 km"))
    clarify(gate("Vai a Bra in due ore", "NEW_ROUTE", "DESTINATION" to "Bra", "DURATION" to "due ore"))
    clarify(gate("Mi organizzi un anello di 75 km", "ROUND_TRIP", "STOP_DISTANCE" to "75 km"))
    quantity(gate("Sosta fra 20 km", "STOP_FUEL", "STOP_DISTANCE" to "20 km"), "STOP_DISTANCE", 20)
    quantity(gate("Caffè senza deviare oltre 3 km", "STOP_COFFEE", "MAX_EXTRA_DISTANCE" to "3 km"), "MAX_EXTRA_DISTANCE", 3)
    preview(gate("Vai in Strada dei 75 km", "NEW_ROUTE", "DESTINATION" to "Strada dei 75 km"))
    // Curviness: explicit high request, contrasts and geographic names.
    check("CURVY_HIGH" in gate("Un anello pieno di curve", "ROUND_TRIP", prefs = setOf("CURVY_MEDIUM")).preferences)
    check("CURVY_HIGH" in gate("Un giro con tante curve senza autostrada", "ROUND_TRIP", prefs = setOf("CURVY_LOW")).preferences)
    clarify(gate("Non voglio un giro pieno di curve", "ROUND_TRIP", prefs = setOf("CURVY_MEDIUM")))
    clarify(gate("Un giro con tante curve, anzi senza curve", "ROUND_TRIP", prefs = setOf("CURVY_LOW")))
    check("CURVY_HIGH" !in gate("Vai a Via Piena di Curve", "NEW_ROUTE", "DESTINATION" to "Via Piena di Curve", prefs = setOf("CURVY_LOW")).preferences)
    // Legacy safe-asphalt and explicit highway preferences, masked place names.
    check("ASPHALT_ONLY" in gate("Vai a Bra", "NEW_ROUTE", "DESTINATION" to "Bra").preferences)
    check("ASPHALT_ONLY" !in gate("Vai a Bra, accetto anche lo sterrato", "NEW_ROUTE", "DESTINATION" to "Bra", prefs = setOf("ASPHALT_ONLY")).preferences)
    check("ASPHALT_ONLY" in gate("Vai a Bra, non accetto lo sterrato", "NEW_ROUTE", "DESTINATION" to "Bra").preferences)
    check("ASPHALT_ONLY" in gate("Vai a Bra, forse accetto lo sterrato", "NEW_ROUTE", "DESTINATION" to "Bra").preferences)
    check("ASPHALT_ONLY" in gate("Vai a Bra, non penso che accetto lo sterrato", "NEW_ROUTE", "DESTINATION" to "Bra").preferences)
    clarify(gate("Vai a Bra, accetto sterrato ma niente ghiaia", "NEW_ROUTE", "DESTINATION" to "Bra"))
    check("ASPHALT_ONLY" in gate("Vai a Via Accetto Sterrato", "NEW_ROUTE", "DESTINATION" to "Via Accetto Sterrato").preferences)
    check("AVOID_HIGHWAYS" in gate("Vai a Bra senza autostrada", "NEW_ROUTE", "DESTINATION" to "Bra").preferences)
    check("AVOID_HIGHWAYS" !in gate("Vai a Bra, non evitare l'autostrada", "NEW_ROUTE", "DESTINATION" to "Bra", prefs = setOf("AVOID_HIGHWAYS")).preferences)
    check("AVOID_HIGHWAYS" in gate("Vai a Bra, forse usa pure l'autostrada", "NEW_ROUTE", "DESTINATION" to "Bra", prefs = setOf("AVOID_HIGHWAYS")).preferences)
    clarify(gate("Vai a Bra senza autostrada, usa pure l'autostrada", "NEW_ROUTE", "DESTINATION" to "Bra"))
    check("AVOID_HIGHWAYS" !in gate("Vai a Via Senza Autostrada", "NEW_ROUTE", "DESTINATION" to "Via Senza Autostrada").preferences)
    val threshold = setOf("AVOID_HIGHWAYS", "HIGHWAY_THRESHOLD")
    quantity(gate("Vai a Bra, evita l'autostrada se impieghi massimo due ore", "NEW_ROUTE", "DESTINATION" to "Bra", "DURATION" to "due ore", prefs = threshold), "HIGHWAY_MAX_DURATION_MIN", 120)
    clarify(gate("Vai a Bra, evita autostrada se risparmi oltre due ore", "NEW_ROUTE", "DESTINATION" to "Bra", "DURATION" to "due ore", prefs = threshold))
    clarify(gate("Vai a Bra in due ore", "NEW_ROUTE", "DESTINATION" to "Bra", "DURATION" to "due ore", prefs = threshold))
    clarify(gate("Vai a Bra, evita autostrada se impieghi oltre 75 km", "NEW_ROUTE", "DESTINATION" to "Bra", "DURATION" to "75 km", prefs = threshold))
    clarify(gate("Vai a Bra con sosta ad Alba", "NEW_ROUTE", "DESTINATION" to "Bra", "STOP_LOCATION" to "Alba"))
    preview(gate("Vai a Bra con caffè ad Alba", "NEW_ROUTE", "DESTINATION" to "Bra", "STOP_LOCATION" to "Alba", prefs = setOf("POI_CAFE", "SERVICE_ALONG_ROUTE")))
    val previous = count
    check(gate("Mantieni la prossima fermata", "REMOVE_NEXT").reason == "preserve_stop")
    check(gate("Non vorrei che tu rimuova la prossima tappa", "REMOVE_NEXT").reason == "preserve_stop")
    clarify(gate("Forse salta la prossima fermata", "REMOVE_NEXT"))
    clarify(gate("Non penso di voler saltare la prossima", "REMOVE_NEXT"))
    clarify(gate("La fermata resta ma togli Alba", "REMOVE_STOP", "STOP_NAME" to "Alba"))
    clarify(gate("Non togliere Alba, cancella Bra", "NO_ACTION"))
    clarify(gate("Andiamo a Torino e poi cerca un bar", "NEARBY_SERVICE", prefs = setOf("POI_BAR")))
    clarify(gate("Vai verso est ma non so dove", "NEW_ROUTE", "DESTINATION" to "est"))
    clarify(gate("Vai a Torino evitando Asti", "NEW_ROUTE", "DESTINATION" to "Torino"))
    quantity(gate("Torno qui, circuito di 95 km", "ROUND_TRIP", "STOP_DISTANCE" to "95 km"), "TARGET_DISTANCE_KM", 95)
    clarify(gate("Torno qui, circuito di 95 km extra", "ROUND_TRIP", "STOP_DISTANCE" to "95 km"))
    check(gate("Cerca un ristorante a Pavia", "NEW_ROUTE", "STOP_LOCATION" to "Pavia", prefs = setOf("POI_RESTAURANT")).effectiveSlots.single().role == "DESTINATION")
    clarify(gate("Cerca un ristorante a Pavia", "NEW_ROUTE", "STOP_LOCATION" to "Pavia", prefs = setOf("POI_FUEL")))
    clarify(gate("Cerca un ristorante a Pavia passando da Lodi", "NEW_ROUTE", "STOP_LOCATION" to "Pavia", prefs = setOf("POI_RESTAURANT")))
    clarify(gate("Vai a Torino a metà strada", "NEW_ROUTE", "DESTINATION" to "Torino", "STOP_HALF" to "a metà strada"))
    quantity(gate("Caffè fra trenta minuti di guida", "STOP_COFFEE", "DURATION" to "trenta minuti di guida"), "STOP_TIME", 30)
    clarify(gate("Caffè massimo trenta minuti", "STOP_COFFEE", "DURATION" to "trenta minuti"))
    clarify(gate("Caffè non al più presto", "STOP_COFFEE"))
    clarify(gate("Caffè al più presto oppure tra 40 minuti", "STOP_COFFEE", "STOP_TIME" to "40 minuti"))
    check(gate("Benzina al più presto", "STOP_FUEL").effectiveSlots.single().role == "STOP_SOON")
    check("ASPHALT_ONLY" in gate("A Torino non vanno bene le strade bianche", "NEW_ROUTE", "DESTINATION" to "Torino").preferences)
    check("ASPHALT_ONLY" !in gate("A Torino vanno bene le strade bianche", "NEW_ROUTE", "DESTINATION" to "Torino").preferences)
    println("V9e6 JVM checks passed: $previous previous and ${count - previous} new policy contrast scenarios; preview only")
}
