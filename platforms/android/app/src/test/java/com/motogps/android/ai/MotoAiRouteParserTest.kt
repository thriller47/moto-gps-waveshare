package com.motogps.android.ai

import org.junit.Assert.*
import org.junit.Test

class MotoAiRouteParserTest {
    @Test fun normalizesItalianServicePoiVariantsAndRejectsUnknownOrTouristCategories() {
        assertEquals("restaurant", MotoAiRouteParser.normalizePoiCategory("ristorante"))
        assertEquals("restaurant", MotoAiRouteParser.normalizePoiCategory("Trattoria"))
        assertEquals("restaurant", MotoAiRouteParser.normalizePoiCategory("pizzeria"))
        assertEquals("restaurant", MotoAiRouteParser.normalizePoiCategory("un ristorante"))
        assertEquals("fuel", MotoAiRouteParser.normalizePoiCategory("benzinaio"))
        assertEquals("fuel", MotoAiRouteParser.normalizePoiCategory("distributore"))
        assertEquals("fuel", MotoAiRouteParser.normalizePoiCategory("carburante"))
        assertEquals("fuel", MotoAiRouteParser.normalizePoiCategory("stazione di servizio"))
        assertEquals("fuel", MotoAiRouteParser.normalizePoiCategory("il benzinaio"))
        assertEquals("hotel", MotoAiRouteParser.normalizePoiCategory("albergo"))
        assertEquals("hotel", MotoAiRouteParser.normalizePoiCategory("B&B"))
        assertEquals("hotel", MotoAiRouteParser.normalizePoiCategory("ostello"))
        assertEquals("hotel", MotoAiRouteParser.normalizePoiCategory("motel"))
        assertEquals("bar", MotoAiRouteParser.normalizePoiCategory("pub"))
        assertEquals("bar", MotoAiRouteParser.normalizePoiCategory("bar"))
        assertEquals("cafe", MotoAiRouteParser.normalizePoiCategory("caffetteria"))
        assertEquals("cafe", MotoAiRouteParser.normalizePoiCategory("caffè"))
        assertEquals("cafe", MotoAiRouteParser.normalizePoiCategory("pasticceria"))

        assertNull(MotoAiRouteParser.normalizePoiCategory("belvedere"))
        assertNull(MotoAiRouteParser.normalizePoiCategory("cascata"))
        assertNull(MotoAiRouteParser.normalizePoiCategory("supermercato"))
        assertNull(MotoAiRouteParser.normalizePoiCategory("null"))
        assertNull(MotoAiRouteParser.normalizePoiCategory("   "))
        assertNull(MotoAiRouteParser.normalizePoiCategory(null))

    }

    @Test fun formatsOfflinePoiNotFoundMessagesCleanly() {
        assertEquals(
            "Nessun distributore trovato nelle vicinanze offline",
            MotoAiRouteParser.poiCategoryNotFoundMessage("fuel")
        )
        assertEquals(
            "Nessun ristorante trovato nelle vicinanze offline",
            MotoAiRouteParser.poiCategoryNotFoundMessage("restaurant")
        )
        assertEquals(
            "Nessun bar trovato nelle vicinanze offline",
            MotoAiRouteParser.poiCategoryNotFoundMessage("bar")
        )
        assertEquals(
            "Nessun caffè trovato nelle vicinanze offline",
            MotoAiRouteParser.poiCategoryNotFoundMessage("cafe")
        )
        assertEquals(
            "Nessun hotel trovato nelle vicinanze offline",
            MotoAiRouteParser.poiCategoryNotFoundMessage("hotel")
        )
    }

    @Test fun routeTargetValidationAndDeferredService() {
        val empty=AiRouteIntent(null,false,CurvyLevel.LOW,false,null)
        assertFalse(empty.hasRouteTarget)
        assertFalse(empty.copy(destination="Torino",noAction=true).hasRouteTarget)
        val named=empty.copy(destination="Asti",poiCategory="hotel")
        assertTrue(named.hasRouteTarget)
        assertFalse(named.deferredService)
        assertFalse(named.isIntermediatePoiStop)
        val along=named.copy(serviceAlongRoute=true)
        assertTrue(along.deferredService)
        assertTrue(along.isIntermediatePoiStop)
        assertEquals("MIDPOINT",MotoAiRouteMapper.effectivePoiStopLocation(along))
        assertTrue(empty.copy(isRoundTrip=true,poiCategory="restaurant").deferredService)
        assertTrue(empty.copy(destination="Torino",avoidHighways=true,maxDurationMin=90).supportsHighwayComparison)
    }

    @Test fun touristCategoriesStaySeparateFromServiceCategories() {
        assertEquals(listOf("belvedere","castello","terme_naturali"),
            MotoAiRouteParser.normalizeTouristCategories(listOf("Belvedere; castello","terme naturali","belvedere","ristorante")))
        assertNull(MotoAiRouteParser.normalizePoiCategory("belvedere"))
    }
}
