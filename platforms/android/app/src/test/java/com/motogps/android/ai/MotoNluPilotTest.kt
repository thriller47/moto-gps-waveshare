package com.motogps.android.ai

import org.junit.Assert.*
import org.junit.Test

class MotoNluPilotTest {
    @Test fun normalizationKeepsOriginalOffsets() {
        val original="Vai a L’Aquila, via Roma 8/A!"
        val input=NluText.normalize(original)
        assertEquals("vai a l aquila via roma 8 a",input.text)
        val start=input.text.indexOf("l aquila")
        val span=NluSpan("DESTINATION",start,start+8,"l aquila")
        assertEquals("L’Aquila",input.restore(original,span).text)
    }
    @Test fun durations() {
        assertEquals(90,NluIntentMapper.duration("un'ora e mezza"))
        assertEquals(120,NluIntentMapper.duration("due ore"))
        assertEquals(45,NluIntentMapper.duration("45 minuti"))
        assertNull(NluIntentMapper.duration("quando arrivo"))
    }
    private fun loop(text:String,quantity:String?=null,waypoint:String?=null):AiRouteIntent {
        val n=NluText.normalize(text)
        val spans=listOfNotNull(quantity?.let { q ->
            val start=n.text.indexOf(q)
            NluSpan("DURATION",start,start+q.length,q)
        },waypoint?.let { q ->
            val start=n.text.indexOf(q)
            NluSpan("WAYPOINT",start,start+q.length,q)
        }).sortedBy { it.start }
        return NluIntentMapper.map(text,NluPrediction(setOf("ROUND_TRIP"),spans,.99),n).intent
    }

    @Test fun kilometresAreNotDurationAndCanBeReadWithoutSpan() {
        for((text,km) in listOf("100 km" to 100,"150 chilometri" to 150,
            "cento chilometri" to 100,"centocinquanta chilometri" to 150,"100km" to 100)) {
            val input="organizza un giro ad anello di $text"
            for(span in listOf(text,null)) {
                val intent=loop(input,span)
                assertEquals(km,intent.targetDistanceKm)
                assertNull(intent.maxDurationMin)
                val plan=MotoAiRouteMapper.map(intent).getOrThrow() as MappedAiRouteAction.CircularTourPlan
                assertEquals(km,plan.distanceKm)
            }
        }
        val timed=loop("giro ad anello di due ore","due ore")
        assertNull(timed.targetDistanceKm)
        assertEquals(120,timed.maxDurationMin)
        assertEquals(90,loop("giro ad anello di un'ora e mezza","un ora e mezza").maxDurationMin)
    }

    @Test fun explicitDistanceAndMandatoryWaypointArePreserved() {
        val intent=loop("giro ad anello di 100 km passando da alba","100 km","alba")
        assertEquals(listOf("alba"),intent.waypoints)
        assertEquals(100,intent.targetDistanceKm)
        val stop=com.motogps.android.viewmodel.PlaceSearchResult("Alba","","Piemonte",44.7,8.0)
        assertEquals(100,MotoAiRouteMapper.effectiveCircularDistanceKm(100,44.0 to 7.0,
            listOf(stop),hasExplicitDuration=false,hasExplicitDistance=true))
    }

    @Test fun invalidOrConflictingLoopQuantitiesAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            loop("giro ad anello di 500 km","500 km")
        }
        assertThrows(IllegalArgumentException::class.java) {
            loop("giro ad anello di 100 km in due ore","due ore")
        }
        assertThrows(IllegalArgumentException::class.java) {
            loop("giro ad anello di 100 km o 150 km","100 km")
        }
        assertThrows(IllegalArgumentException::class.java) {
            loop("giro ad anello di 100,5 km","100 5 km")
        }
    }

    @Test fun asphaltDefaultAndExplicitPermission() {
        fun map(text:String,tags:Set<String>):AiRouteIntent {
            val n=NluText.normalize(text)
            val a=n.text.indexOf("alba")
            return NluIntentMapper.map(text,NluPrediction(tags,listOf(NluSpan("DESTINATION",a,a+4,"alba")),.99),n).intent
        }
        assertTrue(map("Vai a Alba",setOf("POINT_TO_POINT","CURVY_LOW")).asphaltOnly)
        assertFalse(map("Vai a Alba, accetto anche tratti sterrati",setOf("POINT_TO_POINT","ASPHALT_ONLY")).asphaltOnly)
        assertTrue(map("Vai a Alba, non voglio autostrada",setOf("POINT_TO_POINT")).avoidHighways)
        assertTrue(map("Vai a Alba, non accetto anche tratti sterrati",setOf("POINT_TO_POINT")).asphaltOnly)
    }
    @Test fun wrongDestinationCountIsBlocked() {
        val n=NluText.normalize("vai a alba")
        assertThrows(IllegalArgumentException::class.java) {
            NluIntentMapper.map("vai a alba",NluPrediction(setOf("POINT_TO_POINT"),emptyList(),.99),n)
        }
    }
}
