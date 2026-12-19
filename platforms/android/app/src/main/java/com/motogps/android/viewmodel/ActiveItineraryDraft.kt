package com.motogps.android.viewmodel

import com.motogps.android.routing.ValhallaRouteLocations
import kotlin.math.abs

/** Immutable revision of the active itinerary, not a planning preview. */
data class ActiveItinerary(
    val session: Long,
    val destination: PlaceSearchResult,
    val completed: List<PlaceSearchResult>,
    val pending: List<PlaceSearchResult>
)

data class ActiveItineraryDraft(
    val base: ActiveItinerary,
    val destination: PlaceSearchResult = base.destination,
    val pending: List<PlaceSearchResult> = base.pending
) {
    val changed: Boolean get() = destination != base.destination || pending != base.pending
    val canReplaceDestination: Boolean get() = base.destination.displayArea != "Tour circolare"
    val canAdd: Boolean get() = pending.size < ValhallaRouteLocations.MAX_STOPS &&
        revised.size < TourSessionStore.MAX_HISTORY_STOPS
    val revised: List<PlaceSearchResult> get() = base.completed + pending

    fun add(place: PlaceSearchResult, index: Int = pending.size): ActiveItineraryDraft {
        require(canAdd) { "Limite di tappe residue o storico raggiunto" }
        require(index in 0..pending.size) { "Posizione tappa non valida" }
        validatePlace(place)
        require(!same(destination, place) && pending.none { same(it, place) }) {
            "Il luogo è già presente fra le tappe residue o la destinazione"
        }
        return copy(pending = pending.toMutableList().apply { add(index, place) })
    }

    fun remove(index: Int): ActiveItineraryDraft {
        require(index in pending.indices) { "Tappa non disponibile" }
        return copy(pending = pending.filterIndexed { i, _ -> i != index })
    }

    fun move(index: Int, direction: Int): ActiveItineraryDraft {
        require(direction == -1 || direction == 1) { "Spostamento non valido" }
        require(index in pending.indices && index + direction in pending.indices) { "Tappa non disponibile" }
        return copy(pending = pending.toMutableList().apply {
            java.util.Collections.swap(this, index, index + direction)
        })
    }

    fun replaceDestination(place: PlaceSearchResult): ActiveItineraryDraft {
        require(canReplaceDestination) { "La destinazione di ritorno del tour circolare è fissa" }
        validatePlace(place)
        require(pending.none { same(it, place) }) { "La destinazione è già una tappa residua" }
        return copy(destination = place)
    }

    fun validateAgainst(current: ActiveItinerary?) {
        require(current == base) { "L'itinerario è cambiato: riapri la modifica" }
        require(changed) { "Nessuna modifica da applicare" }
        require(pending.size <= ValhallaRouteLocations.MAX_STOPS &&
            revised.size <= TourSessionStore.MAX_HISTORY_STOPS) { "Troppe tappe" }
        require(canReplaceDestination || destination == base.destination) { "Ritorno del tour fisso" }
        validatePlace(destination)
        pending.forEachIndexed { index, place ->
            validatePlace(place)
            require(!same(destination, place) && pending.take(index).none { same(it, place) }) {
                "Tappe duplicate"
            }
        }
    }

    companion object {
        private fun same(a: PlaceSearchResult, b: PlaceSearchResult) =
            abs(a.latitude - b.latitude) < 0.00001 && abs(a.longitude - b.longitude) < 0.00001

        private fun validatePlace(place: PlaceSearchResult) {
            require(place.latitude.isFinite() && place.longitude.isFinite() &&
                place.latitude in -90.0..90.0 && place.longitude in -180.0..180.0) {
                "Coordinate non valide"
            }
            require(!place.requiresRoadAccess) { "Scegli un accesso stradale valido per questo luogo" }
        }
    }
}
