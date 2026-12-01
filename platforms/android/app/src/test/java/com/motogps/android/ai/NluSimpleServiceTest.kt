package com.motogps.android.ai

import org.junit.Assert.*
import org.junit.Test

class NluSimpleServiceTest {
    @Test fun naturalFuelCommandsAreNearby() {
        val phrases=listOf("Mi serve benzina","Devo fare rifornimento","Cerca un benzinaio",
            "Cercami un benzinaio vicino","Devo fare il pieno","Ho bisogno di carburante",
            "Per favore, trovami un distributore di benzina qui vicino, grazie!")
        for (text in phrases) {
            val n=NluText.normalize(text)
            // Deliberately bad raw output: low confidence and spurious destination.
            val raw=NluPrediction(setOf("POINT_TO_POINT"),listOf(NluSpan("DESTINATION",0,2,n.text.substring(0,2))),.40)
            val mapped=NluIntentMapper.map(text,raw,n)
            val intent=mapped.intent
            assertEquals(text,"fuel",intent.poiCategory)
            assertNull(intent.destination)
            assertTrue(intent.waypoints.isEmpty())
            assertNull(intent.poiStopLocation)
            assertNull(intent.maxDurationMin)
            assertFalse(intent.serviceAlongRoute)
            assertFalse(intent.isRoundTrip)
            assertFalse(intent.noAction)
            assertTrue(intent.asphaltOnly)
            assertEquals(text,intent.transcript)
            assertEquals(raw,mapped.raw)
            assertTrue(mapped.review.isNotEmpty())
        }
    }

    @Test fun noPartialMatchesOrGuessing() {
        val phrases=listOf("Non mi serve benzina","Non devo fare rifornimento","Non cercare un benzinaio",
            "Mi serve benzina a Cuneo","Portami ad Alba fermandoci a fare benzina lungo il percorso",
            "Cerca un benzinaio passando da Fossano","Mi serve benzina e un bar",
            "Se devo fare rifornimento te lo dico","Mi serve benzina no un bar",
            "Mi serve benzian","Benzina","Ieri ho detto mi serve benzina")
        for (text in phrases) assertNull(text,NluSimpleService.match(NluText.normalize(text).text))
    }

    @Test fun routeStillUsesModel() {
        val text="Portami ad Alba fermandoci a fare benzina lungo il percorso"
        val n=NluText.normalize(text)
        val a=n.text.indexOf("alba")
        val raw=NluPrediction(setOf("POINT_TO_POINT","CURVY_LOW","ASPHALT_ONLY","POI_FUEL","SERVICE_ALONG_ROUTE"),
            listOf(NluSpan("DESTINATION",a,a+4,"alba")),.99)
        val intent=NluIntentMapper.map(text,raw,n).intent
        assertEquals("Alba",intent.destination)
        assertEquals("fuel",intent.poiCategory)
        assertTrue(intent.serviceAlongRoute)
    }

    @Test fun otherLowConfidenceCommandsStillBlocked() {
        val text="Portami ad Alba"
        assertThrows(IllegalArgumentException::class.java) {
            NluIntentMapper.map(text,NluPrediction(setOf("POINT_TO_POINT"),emptyList(),.40),NluText.normalize(text))
        }
    }
}
