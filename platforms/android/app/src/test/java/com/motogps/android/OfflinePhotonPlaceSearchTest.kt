package com.motogps.android

import com.motogps.android.viewmodel.OfflinePhotonPlaceSearch
import com.motogps.android.viewmodel.PhotonOfflineRanking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflinePhotonPlaceSearchTest {
    private fun place(
        name: String,
        city: String,
        kind: String,
        lat: Double,
        lon: Double = 7.0,
        importance: Double = 0.5
    ) = PhotonOfflineRanking.Candidate(
        name, name, "", city, "", "",
        kind, importance, lat, lon
    )

    @Test fun exactSestriereTownBeatsNearbyStreet() {
        val items = listOf(
            place("Via Sestriere", "Cuneo", "street", 44.39, 7.55),
            place("Sestriere", "Sestriere", "city", 44.96, 6.88),
            place("Via Sestriere", "Torino", "street", 45.06, 7.67))
        val results = PhotonOfflineRanking.rank(items, "Sestriere", 44.39 to 7.55)
        assertEquals("Sestriere", results.first().name)
        assertEquals("city", results.first().kind)
    }

    @Test fun exactNaturalNameBeatsStreetWithSameWords() {
        val items = listOf(
            place("Via Lago Maggiore", "Cuneo", "street", 44.39, 7.55),
            place("Lago Maggiore", "Verbania", "other", 45.93, 8.57))
        val results = PhotonOfflineRanking.rank(items, "Lago Maggiore", 44.39 to 7.55)
        assertEquals("Lago Maggiore", results.first().name)
    }

    @Test fun queryIsCaseAccentAndFtsOperatorIndependent() {
        assertEquals("forli*", OfflinePhotonPlaceSearch.tokenize("FORLÌ"))
        assertEquals("via* roma* torino*",
            OfflinePhotonPlaceSearch.tokenize("Via ROMA, Torino"))
        assertEquals("courma*", OfflinePhotonPlaceSearch.tokenize("Courma"))
        assertEquals("roma* or* 1* 1*",
            OfflinePhotonPlaceSearch.tokenize("Roma OR 1=1"))
        assertEquals("", OfflinePhotonPlaceSearch.tokenize("***"))
    }

    @Test fun cityWinsOverStreetsAndHouseWithSameName() {
        val items = listOf(
            place("Via Courmayeur", "Roma", "street", 41.9),
            place("Courmayeur", "Courmayeur", "house", 45.8),
            place("Courmayeur", "Courmayeur", "city", 45.83))
        val hits = PhotonOfflineRanking.rank(items, "COURMAYEUR", null)
        assertEquals("city", hits.first().kind)
    }

    @Test fun mountainPassBeatsStreetAndHouse() {
        val items = listOf(
            place("Via Passo dello Stelvio", "Brescia", "street", 45.5),
            place("Passo Stelvio", "Bormio", "house", 46.5),
            place("Passo Stelvio", "Stilfserjoch", "locality", 46.52))
        val hits = PhotonOfflineRanking.rank(items, "Passo Stelvio", null)
        assertEquals("locality", hits.first().kind)
    }

    @Test fun targetCityWinsAndDuplicateStreetSegmentsCollapse() {
        val items = listOf(
            place("Via Roma", "Torino di Sangro", "street", 42.1),
            place("Via Roma", "Torino", "street", 45.06),
            place("Via Roma", "Torino", "street", 45.07),
            place("Via Roma", "Torino", "street", 45.08))
        val hits = PhotonOfflineRanking.rank(items, "Via Roma Torino", null)
        assertEquals("Torino", hits.first().city)
        assertEquals(2, hits.size)
    }

    @Test fun genericStreetQueryRanksNearbyAddressesAheadOfDistantExactName() {
        val items = listOf(
            place("Via Roma", "Roma", "street", 41.90, 12.50),
            place("Via Roma 12", "Gallarate", "house", 45.67, 8.78),
            place("Via Roma", "Varese", "street", 45.82, 8.82),
            place("Via Roma", "Gallarate", "street", 45.66, 8.77))
        val hits = PhotonOfflineRanking.rank(items, "Via Roma", 45.67 to 8.78)
        assertEquals("Gallarate", hits[0].city)
        assertEquals("Via Roma 12", hits[0].name)
        assertEquals("Gallarate", hits[1].city)
        assertEquals("Varese", hits[2].city)
        assertEquals("Roma", hits[3].city)
    }

    @Test fun explicitDistantCityOverridesNearbyStreet() {
        val items = listOf(
            place("Via Roma", "Gallarate", "street", 45.67, 8.78),
            place("Via Roma", "Torino", "street", 45.06, 7.68))
        val hits = PhotonOfflineRanking.rank(items, "Via Roma Torino", 45.67 to 8.78)
        assertEquals("Torino", hits[0].city)
    }

    @Test fun torinoCityBeatsNearbyViaAndCorsoTorinoCandidatesFromAfar() {
        val items = listOf(
            place("Via Torino", "Roma", "street", 41.90, 12.49, 0.90),
            place("Corso Torino", "Roma", "street", 41.91, 12.48, 0.85),
            place("Piazza Torino", "Roma", "street", 41.92, 12.51, 0.80),
            place("Via Torino", "Milano", "street", 45.46, 9.18, 0.75),
            place("Corso Torino", "Genova", "street", 44.40, 8.95, 0.75),
            place("Corso Torino", "Asti", "street", 44.90, 8.20, 0.70),
            place("Via Torino", "Cuneo", "street", 44.39, 7.55, 0.70),
            place("Torino di Sangro", "Torino di Sangro", "municipality", 42.19, 14.54, 0.35),
            place("Torino", "Torino", "house", 41.90, 12.50, 0.99),
            place("Torino", "Torino", "town", 45.07, 7.68, 0.30),
            place("Torino", "Torino", "city", 45.0703, 7.6869, 0.85)
        )
        val hits = PhotonOfflineRanking.rank(items, "Torino", 41.90 to 12.49)
        assertEquals("Torino", hits.first().name)
        assertEquals("city", hits.first().kind)
        assertEquals(45.0703, hits.first().lat, 0.001)
    }

    @Test fun torinoResolvesCityWhileViaTorinoResolvesStreetAndNotCity() {
        val items = listOf(
            place("Torino", "Torino", "city", 45.0703, 7.6869, 0.95),
            place("Via Torino", "Milano", "other", 45.4642, 9.1859, 0.90),
            place("Via Torino 12", "Milano", "house", 45.4645, 9.1862, 0.40),
            place("Via Torino", "Milano", "street", 45.4640, 9.1855, 0.50),
            place("Via Torino", "Roma", "city", 41.9000, 12.5000, 0.99)
        )

        val cityHits = PhotonOfflineRanking.rank(items, "Torino", 45.46 to 9.18)
        assertEquals("Torino", cityHits.first().name)
        assertEquals("city", cityHits.first().kind)

        val streetHits = PhotonOfflineRanking.rank(items, "Via Torino", null)
        assertEquals("Via Torino", streetHits.first().name)
        assertEquals("street", streetHits.first().kind)
        assertNotEquals("city", streetHits.first().kind)
    }

    @Test fun roadPrefixesAndHouseNumbersDisableCityBoost() {
        for (roadQuery in listOf(
            "via torino",
            "viale certosa",
            "corso torino",
            "piazza torino",
            "piazzale loreto",
            "largo augusto",
            "strada del colle",
            "vicolo stretto",
            "ss 36",
            "sp 11",
            "torino 12",
            "garibaldi 15a"
        )) {
            assertTrue("Expected road query for '$roadQuery'", PhotonOfflineRanking.isRoadQuery(roadQuery))
        }
        assertFalse(PhotonOfflineRanking.isRoadQuery("torino"))
        assertFalse(PhotonOfflineRanking.isRoadQuery("domodossola"))

        val items = listOf(
            place("Torino", "Torino", "city", 45.0703, 7.6869, 0.95),
            place("Torino 12", "Milano", "house", 45.46, 9.18, 0.30),
            place("Piazzale Torino", "Milano", "city", 45.46, 9.18, 0.90),
            place("Piazzale Torino", "Milano", "street", 45.46, 9.18, 0.40)
        )
        val piazzaleHits = PhotonOfflineRanking.rank(items, "Piazzale Torino", null)
        assertEquals("Piazzale Torino", piazzaleHits.first().name)
        assertEquals("street", piazzaleHits.first().kind)

        val houseHits = PhotonOfflineRanking.rank(items, "Torino 12", null)
        assertEquals("Torino 12", houseHits.first().name)
        assertEquals("house", houseHits.first().kind)
    }

    @Test fun explicitMunicipalityAndTownBeatNearbyHomonymousStreets() {
        val items = listOf(
            place("Via Asti", "Roma", "street", 41.90, 12.50, 0.90),
            place("Corso Asti", "Alba", "street", 44.70, 8.03, 0.80),
            place("Asti", "Asti", "municipality", 44.90, 8.20, 0.70)
        )
        val hits = PhotonOfflineRanking.rank(items, "Asti", 41.90 to 12.50)
        assertEquals("Asti", hits.first().name)
        assertEquals("municipality", hits.first().kind)
    }

    @Test fun fuzzyCompactAndLevenshteinMatchResolvesDomoOssolaAndStelvioWithLengthGuard() {
        val candidates = listOf(
            place("Via Domodossola", "Milano", "street", 45.48, 9.16, 0.70),
            place("Domodossola", "Domodossola", "town", 46.11, 8.29, 0.65)
        )
        val fuzzyHits = PhotonOfflineRanking.rankFuzzyMatches(
            candidates,
            "domo ossola",
            45.48 to 9.16
        )
        assertEquals("Domodossola", fuzzyHits.first().name)
        assertEquals("town", fuzzyHits.first().kind)

        assertTrue(PhotonOfflineRanking.isFuzzyMatch("passio dello stelio", "Passo dello Stelvio"))
        assertFalse(PhotonOfflineRanking.isFuzzyMatch("roma", "Como"))
    }
}
