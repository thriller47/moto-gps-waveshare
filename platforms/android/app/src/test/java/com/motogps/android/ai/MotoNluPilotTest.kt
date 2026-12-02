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
