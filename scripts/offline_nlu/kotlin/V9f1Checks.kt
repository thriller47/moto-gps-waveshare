package com.motogps.android.ai

/** Injected outputs isolate policy from neural accuracy. Never training data. */
fun main() {
    val active = V9RouteState(true, listOf("Susa", "Rivoli"), 0, "Asti")
    val idle = V9RouteState(false)
    var count = 0
    fun input(text: String, vararg fields: Pair<String, String>, intent: String = "NEW_ROUTE",
              prefs: Set<String> = emptySet()): V9Input {
        return V9Input(text, intent, fields.map { (role, value) ->
            val start = text.indexOf(value)
            require(start >= 0)
            V9Slot(role, start, start + value.length, value)
        }.sortedBy { it.start }, prefs)
    }
    fun expect(p: V9Input, state: V9RouteState, reason: String) {
        val d = V9Guard.checkF1(p, state)
        val prior = V9Guard.check(p, state)
        check(d.reason == reason) { "$p $state $d" }
        check(d == prior || d == V9Decision(V9Disposition.CLARIFY, reason))
        count++
    }
    val old = "REJECTED_LOCATION" to "Asti"
    val dest = "DESTINATION" to "Ivrea"
    val correction = input("Al posto di Asti raggiungi Ivrea", old, dest)
    expect(correction, idle, "preview_only")
    expect(correction, active, "new_route_or_edit")
    expect(correction, active.copy(destination="Biella"), "new_route_or_edit")
    val edit = correction.copy(intent="REPLACE_DESTINATION",
        slots=correction.slots.map { if (it.role == old.first) it.copy(role="PREVIOUS_PLACE") else it })
    expect(edit, idle, "no_editable_route")
    expect(edit, active, "confirm_route_change")
    expect(edit, active.copy(destination="Biella"), "previous_destination_mismatch")
    expect(edit, active.copy(pending=listOf("Asti")), "ambiguous_previous_place")
    val replace = input("Cambia la meta con Ivrea", dest, intent="REPLACE_DESTINATION")
    expect(replace, active.copy(destination=null), "missing_current_destination")
    expect(replace, active.copy(destination="Ivrea"), "unchanged_destination")
    val remove = input("Togli Susa", "STOP_NAME" to "Susa", intent="REMOVE_STOP")
    expect(remove, active, "confirm_route_change")
    expect(remove, active.copy(pending=listOf("Rivoli"), completed=1), "stop_name_not_unique")
    expect(remove, active.copy(pending=listOf("Susa","Susa")), "stop_name_not_unique")
    expect(input("Togli la deviazione e raggiungi Ivrea", dest), active, "new_route_or_edit")
    expect(input("Nuovo viaggio a Ivrea", dest), active, "confirm_route_change")
    expect(input("Circuito in direzione nord est", intent="ROUND_TRIP"), idle, "unsupported_direction")
    expect(input("Vai a Ivrea solo in autostrada", dest), idle, "unsupported_highway_preference")
    expect(input("Vai a Ivrea preferibilmente in autostrada", dest), idle, "unsupported_highway_preference")
    expect(input("Vai a Ivrea non prendere l'autostrada", dest), idle, "preview_only")
    expect(input("Vai a Ivrea usa pure l'autostrada", dest), idle, "preview_only")
    val place = "stazione di Ivrea"
    expect(input("Vai alla $place", dest), idle, "incomplete_destination")
    expect(input("Vai alla $place", "DESTINATION" to place), idle, "preview_only")
    expect(input("Distributore vicino a Ivrea", dest, prefs=setOf("POI_FUEL","SERVICE_ALONG_ROUTE")), idle, "service_scope_unclear")
    expect(input("Bar vicino a Ivrea", dest, prefs=setOf("POI_BAR")), idle, "preview_only")
    expect(input("Togli Ivrea", dest, intent="NO_ACTION"), active, "no_action")
    expect(input("In direzione ovest", intent="REJECT"), idle, "model_reject")
    expect(replace.copy(slots=listOf(V9Slot("DESTINATION", -1, 0, "X"))), active, "invalid_offsets")
    println("V9f.1 policy checks passed: $count")
}
