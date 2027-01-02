package com.motogps.android.viewmodel

import com.motogps.android.ai.AiRouteIntent
import com.motogps.android.ai.CurvyLevel
import com.motogps.android.ai.MotoAiRouteMapper
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class Rc6VoicePoiFallbackTest {
    private val intent = AiRouteIntent(destination = null, avoidHighways = false,
        curvyLevel = CurvyLevel.LOW, isRoundTrip = false, maxDurationMin = null,
        poiCategory = "fuel")

    @Test fun onlineCandidateDoesNotProduceMissingIndexError() = runBlocking {
        val point = PlaceSearchResult("Fuel", "", "", 44.0, 7.0, searchSource = "Photon online")
        val selected = MotoAiRouteMapper.resolveServicePoiSelectionWithSearch(
            intent, 44.0 to 7.0, searchPlace = { _, _ -> error("Unexpected name lookup") },
            searchCategoryPois = { category, centerLat, centerLon, _ ->
                assertEquals("fuel", category)
                assertEquals(44.0, centerLat, 0.0)
                assertEquals(7.0, centerLon, 0.0)
                OfflinePoiCategorySearch.ExactCategoryQueryResult(false, 15.0, listOf(point),
                    OfflinePoiCategorySearch.OnlineStatus.OK)
            })!!
        assertFalse(selected.indexAvailable)
        assertNull(selected.errorMessage)
        assertEquals(point, selected.selectedPlace)
    }

    @Test fun networkFailureIsDifferentFromEmptyResults() = runBlocking {
        suspend fun lookup(status: OfflinePoiCategorySearch.OnlineStatus) =
            MotoAiRouteMapper.resolveServicePoiSelectionWithSearch(
                intent, 44.0 to 7.0, searchPlace = { _, _ -> error("Unexpected name lookup") },
                searchCategoryPois = { _, _, _, _ ->
                    OfflinePoiCategorySearch.ExactCategoryQueryResult(false, 15.0, emptyList(), status)
                })!!
        val unavailable = lookup(OfflinePoiCategorySearch.OnlineStatus.UNAVAILABLE)
        val empty = lookup(OfflinePoiCategorySearch.OnlineStatus.OK)
        assertNull(unavailable.selectedPlace)
        assertTrue(unavailable.errorMessage.orEmpty().contains("connessione"))
        assertNull(empty.selectedPlace)
        assertFalse(empty.errorMessage.orEmpty().contains("indice poi_places"))
        assertNotEquals(unavailable.errorMessage, empty.errorMessage)
    }
}
