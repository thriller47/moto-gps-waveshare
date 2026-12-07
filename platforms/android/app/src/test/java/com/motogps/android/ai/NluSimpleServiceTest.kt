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

    @Test fun directNearbyServiceCommandsUseTheCanonicalOfflineCategories() {
        val phrases = listOf(
            "Cerca un ristorante" to "restaurant",
            "Cerca ristoranti intorno a me" to "restaurant",
            "Cerco un bar" to "bar",
            "Trova un caffè qui vicino" to "cafe",
            "Trovami un hotel nelle vicinanze" to "hotel",
            "Cerca un distributore" to "fuel"
        )
        for ((text, category) in phrases) {
            val n = NluText.normalize(text)
            val raw = NluPrediction(setOf("NO_ACTION"), emptyList(), .40)
            val intent = NluIntentMapper.map(text, raw, n).intent
            assertEquals(text, category, intent.poiCategory)
            assertEquals(category, MotoAiRouteParser.normalizePoiCategory(category))
            assertNull(intent.destination)
            assertNull(intent.poiStopLocation)
            assertFalse(intent.serviceAlongRoute)
            assertFalse(intent.isRoundTrip)
            assertFalse(intent.noAction)
        }
        for (text in listOf("Non cercare un bar", "Cerco un ristorante a Cuneo",
            "Cerca un hotel e un bar", "Cerca un ristorante a metà strada",
            "Cerca un bar passando da Alba", "Cerca un caffè se piove")) {
            assertNull(text, NluSimpleService.match(NluText.normalize(text).text))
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

    @Test fun implicitServiceAtNamedDestination() {
        val examples=listOf(
            "Voglio mangiare qualcosa a Mondovì" to "restaurant",
            "Vorrei pranzare a Mondovì" to "restaurant",
            "Vorrei prendere un caffè a Mondovì" to "cafe",
            "Devo dormire a Mondovì" to "hotel"
        )
        for ((text,category) in examples) {
            val n=NluText.normalize(text)
            val a=n.text.indexOf("mondovì")
            val raw=NluPrediction(setOf("POINT_TO_POINT","CURVY_LOW","ASPHALT_ONLY"),
                listOf(NluSpan("DESTINATION",a,a+7,"mondovì")),.95)
            val mapped=NluIntentMapper.map(text,raw,n)
            assertEquals(text,category,mapped.intent.poiCategory)
            assertEquals("Mondovì",mapped.intent.destination)
            assertFalse(mapped.intent.serviceAlongRoute)
            assertFalse(mapped.intent.isIntermediatePoiStop)
            assertNull(mapped.intent.poiStopLocation)
            assertTrue(mapped.review.isNotEmpty())
        }
    }

    @Test fun simpleImplicitServicesNearby() {
        for ((text,category) in listOf("Ho fame" to "restaurant","Vorrei un caffè" to "cafe","Mi serve un hotel" to "hotel","Posto dove dormire" to "hotel","Un posto dove dormire" to "hotel","Devo trovare un posto dove dormire" to "hotel")) {
            val n=NluText.normalize(text)
            val raw=NluPrediction(setOf("NO_ACTION"),emptyList(),.40)
            val intent=NluIntentMapper.map(text,raw,n).intent
            assertEquals(category,intent.poiCategory)
            assertNull(intent.destination)
            assertFalse(intent.serviceAlongRoute)
        }
    }

    @Test fun anchoredRuleRequiresExactSingleDestinationAndSimpleIntent() {
        val text="Voglio mangiare qualcosa a Mondovì"
        val n=NluText.normalize(text)
        val a=n.text.indexOf("mondovì")
        val d=NluSpan("DESTINATION",a,a+7,"mondovì")
        val raw=NluPrediction(setOf("POINT_TO_POINT","CURVY_LOW","ASPHALT_ONLY"),listOf(d),.95)
        assertEquals("restaurant",NluSimpleService.categoryAtDestination(n.text,raw))
        assertNull(NluSimpleService.categoryAtDestination(n.text,raw.copy(modeConfidence=.40)))
        assertEquals("restaurant",NluSimpleService.categoryAtDestination(n.text,raw.copy(tags=raw.tags+"SERVICE_ALONG_ROUTE")))
        assertEquals("restaurant",NluSimpleService.categoryAtDestination(n.text,raw.copy(tags=raw.tags+setOf("SERVICE_ALONG_ROUTE","MIDPOINT"))))
        assertNull(NluSimpleService.categoryAtDestination(n.text,raw.copy(tags=raw.tags+"POI_HOTEL")))
        assertNull(NluSimpleService.categoryAtDestination(n.text,raw.copy(spans=listOf(d.copy(role="WAYPOINT")))))
        assertNull(NluSimpleService.categoryAtDestination(n.text,raw.copy(spans=emptyList())))
        assertNull(NluSimpleService.categoryAtDestination(n.text+" e poi alba",raw))
        val denied="non "+n.text
        assertNull(NluSimpleService.categoryAtDestination(denied,raw.copy(spans=listOf(d.copy(start=d.start+4,end=d.end+4)))))
        assertNull(NluSimpleService.match("non voglio mangiare"))
        assertNull(NluSimpleService.match("ho fame ma non voglio fermarmi"))
        assertNull(NluSimpleService.match("non devo trovare un posto dove dormire"))
        assertNull(NluSimpleService.match("posto dove dormire e poi alba"))
    }

    @Test fun directServiceSearchNeverBecomesMidpoint() {
        val examples=listOf(
            Triple("Cerca un ristorante a Torino","Torino","restaurant"),
            Triple("Cerco un ristorante a Canicattì","Canicattì","restaurant"),
            Triple("Cercami un ristorante a Reggio Calabria","Reggio Calabria","restaurant"),
            Triple("Cerca un bar ad Alba","Alba","bar"),
            Triple("Trovami un hotel a Sestriere","Sestriere","hotel"),
            Triple("Cerca un benzinaio a Fossano","Fossano","fuel"),
            Triple("Cerca un caffè a Mondovì","Mondovì","cafe")
        )
        for ((text,city,category) in examples) {
            val n=NluText.normalize(text)
            val lower=NluText.normalize(city).text
            val start=n.text.indexOf(lower)
            val span=NluSpan("DESTINATION",start,start+lower.length,lower)
            for (extra in listOf(setOf("SERVICE_ALONG_ROUTE"),setOf("SERVICE_ALONG_ROUTE","MIDPOINT"),setOf("MIDPOINT"))) {
                val raw=NluPrediction(setOf("POINT_TO_POINT","CURVY_LOW","ASPHALT_ONLY","POI_"+category.uppercase(java.util.Locale.ROOT))+extra,listOf(span),.95)
                val mapped=NluIntentMapper.map(text,raw,n)
                assertEquals(text,city,mapped.intent.destination)
                assertEquals(text,category,mapped.intent.poiCategory)
                assertFalse(text,mapped.intent.serviceAlongRoute)
                assertNull(mapped.intent.poiStopLocation)
                assertFalse(text,mapped.intent.isIntermediatePoiStop)
                assertNull(MotoAiRouteMapper.effectivePoiStopLocation(mapped.intent))
                assertTrue(mapped.review.isNotEmpty())
            }
        }
    }

    @Test fun genuineMidpointStopIsPreserved() {
        val text="Portami a Torino e cerca un ristorante a metà strada"
        val n=NluText.normalize(text)
        val a=n.text.indexOf("torino")
        val raw=NluPrediction(setOf("POINT_TO_POINT","CURVY_LOW","ASPHALT_ONLY","POI_RESTAURANT","SERVICE_ALONG_ROUTE","MIDPOINT"),
            listOf(NluSpan("DESTINATION",a,a+6,"torino")),.95)
        assertNull(NluSimpleService.categoryAtDestination(n.text,raw))
        val intent=NluIntentMapper.map(text,raw,n).intent
        assertEquals("Torino",intent.destination)
        assertEquals("restaurant",intent.poiCategory)
        assertTrue(intent.isIntermediatePoiStop)
        assertTrue(intent.serviceAlongRoute)
        assertEquals("MIDPOINT",MotoAiRouteMapper.effectivePoiStopLocation(intent))
    }

    @Test fun directSearchWithExtraRouteClauseIsNotRewritten() {
        val text="Cerca un ristorante a Torino passando da Alba"
        val n=NluText.normalize(text)
        val a=n.text.indexOf("torino")
        val b=n.text.indexOf("alba")
        val tags=setOf("POINT_TO_POINT","POI_RESTAURANT","SERVICE_ALONG_ROUTE")
        val d=NluSpan("DESTINATION",a,a+6,"torino")
        val w=NluSpan("WAYPOINT",b,b+4,"alba")
        assertNull(NluSimpleService.categoryAtDestination(n.text,NluPrediction(tags,listOf(d,w),.95)))
        assertNull(NluSimpleService.categoryAtDestination(n.text,NluPrediction(tags,listOf(d),.95)))
        assertNull(NluSimpleService.categoryAtDestination(n.text,NluPrediction(tags,listOf(d.copy(end=n.text.length,text=n.text.substring(a))),.95)))
    }

    @Test fun otherLowConfidenceCommandsStillBlocked() {
        val text="Portami ad Alba"
        assertThrows(IllegalArgumentException::class.java) {
            NluIntentMapper.map(text,NluPrediction(setOf("POINT_TO_POINT"),emptyList(),.40),NluText.normalize(text))
        }
    }
}
