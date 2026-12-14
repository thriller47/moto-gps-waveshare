package com.motogps.android.viewmodel

import org.junit.Assert.*
import org.junit.Test

class ActiveItineraryDraftTest {
    private fun place(n: Int) = PlaceSearchResult("P$n", "", "", 44.0 + n * 0.01, 7.0)
    private val base = ActiveItinerary(1, place(9), listOf(place(1)), listOf(place(2), place(3)))

    @Test fun editPreservesCompletedPrefixAndOrder() {
        val original = ActiveItineraryDraft(base)
        val edited = original.add(place(4), 0).move(2, -1).remove(1)
        assertEquals(listOf(place(1), place(4), place(2)), edited.revised)
        assertEquals(base.pending, original.pending)
        edited.validateAgainst(base)
    }

    @Test fun rejectsDuplicateAndUnresolvedAccess() {
        val d = ActiveItineraryDraft(base)
        assertThrows(IllegalArgumentException::class.java) { d.add(place(2)) }
        assertThrows(IllegalArgumentException::class.java) { d.add(place(9)) }
        assertThrows(IllegalArgumentException::class.java) { d.add(place(5).copy(requiresRoadAccess = true)) }
    }

    @Test fun staleProgressOrSessionCannotCommit() {
        val d = ActiveItineraryDraft(base).remove(0)
        assertThrows(IllegalArgumentException::class.java) { d.validateAgainst(base.copy(session = 2)) }
        assertThrows(IllegalArgumentException::class.java) {
            d.validateAgainst(base.copy(completed = base.completed + place(2), pending = listOf(place(3))))
        }
    }

    @Test fun destinationAndCapacity() {
        val d = ActiveItineraryDraft(base).replaceDestination(place(8))
        d.validateAgainst(base)
        assertEquals(place(8), d.destination)
        val circular = base.copy(destination = base.destination.copy(displayArea = "Tour circolare"))
        assertThrows(IllegalArgumentException::class.java) { ActiveItineraryDraft(circular).replaceDestination(place(8)) }
        val full = base.copy(pending = (10..17).map(::place))
        assertFalse(ActiveItineraryDraft(full).canAdd)
        assertThrows(IllegalArgumentException::class.java) { ActiveItineraryDraft(full).add(place(18)) }
        val resumed = base.copy(completed = (1..10).map(::place), pending = listOf(place(11)))
        val later = ActiveItineraryDraft(resumed).add(place(12))
        later.validateAgainst(resumed)
        assertEquals(12, later.revised.size)
    }
}
