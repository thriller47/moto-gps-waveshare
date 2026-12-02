package com.motogps.android

import com.motogps.android.viewmodel.OfflinePoiCategorySearch
import com.motogps.android.viewmodel.PlaceSearchResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflinePoiCategorySearchTest {
    @Test fun foodAliasesMapToRealOsmCategories() {
        assertEquals(listOf("restaurant"),
            OfflinePoiCategorySearch.categories("Trattoria"))
        assertEquals(listOf("restaurant"),
            OfflinePoiCategorySearch.categories("Ristoranti"))
        assertEquals(listOf("bar", "cafe"),
            OfflinePoiCategorySearch.categories("BAR"))
        assertEquals(listOf("cafe", "bar"),
            OfflinePoiCategorySearch.categories("caffè"))
    }

    @Test fun lodgingAliasesShareTheSameCategory() {
        for (query in listOf("albergo", "hotel", "motel", "affittacamere", "ostello")) {
            assertEquals(query, listOf("hotel"),
                OfflinePoiCategorySearch.categories(query))
        }
    }

    @Test fun fuelAliasesAndOrdinaryNameSearchRemainSeparate() {
        for (query in listOf(
                "distributore", "distributori", "benzinaio", "benzinai",
                "distributore benzina", "distributori benzina",
                "distributore carburante", "distributori carburante",
                "stazione di servizio", "stazioni di servizio")) {
            assertEquals(query, listOf("fuel"),
                OfflinePoiCategorySearch.categories(query))
        }
        assertTrue(OfflinePoiCategorySearch.categories("Eni").isEmpty())
        assertTrue(OfflinePoiCategorySearch.categories("La Pergola").isEmpty())
        assertTrue(OfflinePoiCategorySearch.categories("Via Roma").isEmpty())
        assertTrue(OfflinePoiCategorySearch.categories("Hotel Torino").isEmpty())
    }

    @Test fun dedupeAndSelectExactPoisRanksByHaversineDeduplicatesAndCapsAtFour() {
        val centerLat = 44.9007
        val centerLon = 8.2064

        fun fuelCandidate(name: String, lat: Double, lon: Double) = PlaceSearchResult(
            name = name,
            address = "Distributore",
            displayArea = "Asti",
            latitude = lat,
            longitude = lon,
            requiresRoadAccess = false,
            searchSource = "Photon POI",
            photonKind = "fuel"
        )

        val closest = fuelCandidate("Eni Station", 44.9097, centerLon)
        val duplicateSameNameWay = fuelCandidate("Eni Station", 44.9102, centerLon)
        val duplicateSameSpot = fuelCandidate("Eni Cafe", 44.9098, centerLon)
        val second = fuelCandidate("Q8", 44.9207, centerLon)
        val third = fuelCandidate("IP", 44.9357, centerLon)
        val fourth = fuelCandidate("Esso", 44.9507, centerLon)
        val fifth = fuelCandidate("Tamoil", 44.9707, centerLon)
        val outside15Km = fuelCandidate("Far Fuel", 45.1007, centerLon)

        val shuffled = listOf(
            outside15Km,
            fifth,
            duplicateSameSpot,
            second,
            fourth,
            duplicateSameNameWay,
            third,
            closest
        )

        val selected15 = OfflinePoiCategorySearch.dedupeAndSelectExactPois(
            rawCandidates = shuffled,
            centerLat = centerLat,
            centerLon = centerLon,
            maxRadiusKm = 15.0,
            limit = 4
        )
        assertEquals(listOf("Eni Station", "Q8", "IP", "Esso"), selected15.map { it.name })

        val distances = selected15.map { requireNotNull(it.distanceMeters) }
        assertTrue(distances.first() in 950.0..1050.0)
        assertTrue(distances.all { it <= 15_000.0 })
        for (i in 0 until distances.lastIndex) {
            assertTrue(distances[i] <= distances[i + 1])
        }

        val expanded30 = OfflinePoiCategorySearch.dedupeAndSelectExactPois(
            rawCandidates = shuffled,
            centerLat = centerLat,
            centerLon = centerLon,
            maxRadiusKm = 30.0,
            limit = 10
        )
        assertEquals(
            listOf("Eni Station", "Q8", "IP", "Esso", "Tamoil", "Far Fuel"),
            expanded30.map { it.name }
        )
    }

    @Test fun italianSubtypeLabelsAndHaversineDistanceBehaveAsExpected() {
        assertEquals("Fast food", OfflinePoiCategorySearch.italianSubtypeLabel("fast_food", "restaurant"))
        assertEquals("Affittacamere", OfflinePoiCategorySearch.italianSubtypeLabel("guest_house", "hotel"))
        assertEquals("Distributore", OfflinePoiCategorySearch.italianSubtypeLabel("unknown_sub", "fuel"))

        assertEquals(0.0, OfflinePoiCategorySearch.haversineMeters(44.9007, 8.2064, 44.9007, 8.2064), 1e-6)
        val oneKmStep = OfflinePoiCategorySearch.haversineMeters(44.9007, 8.2064, 44.9097, 8.2064)
        assertTrue(oneKmStep in 990.0..1015.0)
    }
}
