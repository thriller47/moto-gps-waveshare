package com.motogps.android.viewmodel

import com.motogps.android.ai.MotoAiRouteParser
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class RoadDnaServiceSearchTest {
    private fun place(name: String, lat: Double, kind: String = "restaurant") =
        PlaceSearchResult(name, "", "", lat, 7.5, photonKind = kind)

    @Test fun mapCategoriesUseSameCanonicalServiceKeysAsBertino() {
        assertEquals(listOf("restaurant"), RoadDnaServiceSearch.categories("ristoranti"))
        assertEquals(listOf("hotel"), RoadDnaServiceSearch.categories("hotel"))
        assertEquals(listOf("bar", "cafe"), RoadDnaServiceSearch.categories("bar_cafe"))
        assertEquals(listOf("fuel"), RoadDnaServiceSearch.categories("distributori"))
        for (id in listOf("ristoranti", "hotel", "bar_cafe", "distributori")) {
            for (key in RoadDnaServiceSearch.categories(id))
                assertEquals(key, MotoAiRouteParser.normalizePoiCategory(key))
        }
        assertTrue(RoadDnaServiceSearch.categories("consigliati").isEmpty())
        assertTrue(RoadDnaServiceSearch.categories("divertimenti").isEmpty())
    }

    @Test fun searchUsesSelectedRadiusAndDistanceNotTouristScore() {
        val hits = RoadDnaServiceSearch.nearbyWithSearch(44.5, 7.5, 2, "ristoranti") { category, lat, lon, radii, limit ->
            assertEquals("restaurant", category)
            assertEquals(44.5, lat, 0.0)
            assertEquals(7.5, lon, 0.0)
            assertEquals(listOf(2.0), radii)
            assertEquals(60, limit)
            OfflinePoiCategorySearch.ExactCategoryQueryResult(true, 2.0, listOf(
                place("Lontano", 44.530),
                place("Secondo", 44.510),
                place("Primo", 44.505),
                place("Primo", 44.5051)))
        }
        assertEquals(listOf("Primo", "Secondo"), hits.map { it.name })
        assertTrue(hits.all { it.serviceCategory == "restaurant" && !it.exactLocation &&
            it.distanceMeters <= 2000 })
    }

    @Test fun barsAndCafesAreCombinedAndOrdered() {
        val calls = mutableListOf<String>()
        val hits = RoadDnaServiceSearch.nearbyWithSearch(44.5, 7.5, 5, "bar_cafe") { kind, _, _, radii, _ ->
            calls.add(kind)
            assertEquals(listOf(5.0), radii)
            val candidate = if (kind == "bar") place("Pub", 44.510, "pub")
                else place("Caffe", 44.503, "cafe")
            OfflinePoiCategorySearch.ExactCategoryQueryResult(true, 5.0, listOf(candidate))
        }
        assertEquals(listOf("bar", "cafe"), calls)
        assertEquals(listOf("Caffe", "Pub"), hits.map { it.name })
        assertEquals(listOf("cafe", "bar"), hits.map { it.serviceCategory })
    }

    @Test(expected = IOException::class)
    fun oldPhotonWithoutIndexIsNotMistakenForEmptyCategory() {
        RoadDnaServiceSearch.nearbyWithSearch(44.5, 7.5, 5, "hotel") { _, _, _, _, _ ->
            OfflinePoiCategorySearch.ExactCategoryQueryResult(false, 0.0, emptyList())
        }
    }

    @Test fun onlineAddsOnlyDistinctServicesInsideRadius() {
        val offline = listOf(RoadDnaPoi("Trattoria Roma", "Ristorante", false, 500,
            44.505, 7.5, serviceCategory = "restaurant"))
        fun geo(name: String, lat: Double) = RoadDnaOnlinePoi(
            name, "catering.restaurant", 0, "Geoapify", lat, 7.5)
        val result = RoadDnaServiceSearch.additionalOnline(offline, listOf(
            geo("Trattoria Roma", 44.5052), geo("Trattoria Roma", 44.515),
            geo("Altro", 44.503), geo("Altro", 44.5031), geo("Fuori", 44.55)),
            44.5, 7.5, 2)
        assertEquals(listOf("Altro", "Trattoria Roma"), result.map { it.name })
        assertTrue(result.all { it.distanceMeters <= 2000 })
    }

    @Test fun onlineGeographicRecommendationsAlsoDiversifyExistingCategories() {
        val views = (0 until 24).map { i ->
            RoadDnaOnlinePoi("Belvedere $i", "tourism.attraction.viewpoint", 500 + i,
                "Geoapify", 44.505 + i * 0.00001, 7.5)
        }
        val castle = RoadDnaOnlinePoi("Castello", "tourism.sights.castle", 1200,
            "Geoapify", 44.511, 7.5)
        val museum = RoadDnaOnlinePoi("Museo", "museums", 1500,
            "OpenTripMap", 44.513, 7.5)
        val result = RoadDnaOnline.selectZonePlaces(
            RoadDnaOnline.rankPlaces(views + listOf(castle, museum)), "consigliati")
        assertEquals(15, result.size)
        assertTrue(result.contains(castle))
        assertTrue(result.contains(museum))
    }

    @Test fun recommendedSelectionDiversifiesWithoutHardQuotas() {
        val panoramas = (0 until 24).map { i ->
            RoadDnaPoi("Belvedere $i", "belvedere", false, 500 + i,
                44.505 + i * 0.00001, 7.5, true)
        }
        val castle = RoadDnaPoi("Castello", "castello", false, 1200, 44.511, 7.5, true)
        val museum = RoadDnaPoi("Museo", "museo", false, 1500, 44.513, 7.5, true)
        val park = RoadDnaPoi("Parco", "parco", false, 50, 44.5005, 7.5, true)
        val results = RoadDnaOfflineFilter.select(panoramas + listOf(castle, museum, park), "consigliati", 5)
        assertEquals(5, results.size)
        assertTrue(results.contains(castle))
        assertTrue(results.contains(museum))
        assertFalse(results.contains(park))
        assertEquals(5, RoadDnaOfflineFilter.select(panoramas, "consigliati", 5).size)
        assertEquals(results, RoadDnaOfflineFilter.select(
            (panoramas + listOf(castle, museum, park)).reversed(), "consigliati", 5))
    }
}
