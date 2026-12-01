package com.motogps.android.ai

import org.junit.Assert.*
import org.junit.Test

class MotoNluFixtureParityTest {
    private val text="non petralia sottana ma amatrice"
    private val tags=setOf("POINT_TO_POINT","CURVY_LOW","ASPHALT_ONLY")
    private fun span(role:String,value:String):NluSpan {
        val a=text.indexOf(value)
        return NluSpan(role,a,a+value.length,value)
    }
    private val rejected=span("REJECTED_LOCATION","petralia")
    private val full=span("REJECTED_LOCATION","petralia sottana")
    private val dest=span("DESTINATION","amatrice")
    private fun compare(expected:List<NluSpan>,actual:List<NluSpan>,actualTags:Set<String> = tags)=
        NluFixtureParity.classify(text,tags,expected,NluPrediction(actualTags,actual,.99))

    @Test fun exactAccepted() {
        assertEquals(NluFixtureMatch.EXACT,compare(listOf(rejected,dest),listOf(rejected,dest)))
    }
    @Test fun oneTrailingWordOnRejectedOnly() {
        assertEquals(NluFixtureMatch.REJECTED_BOUNDARY_EXTENSION,compare(listOf(rejected,dest),listOf(full,dest)))
        assertEquals(NluFixtureMatch.DIFFERENT,compare(listOf(full,dest),listOf(rejected,dest)))
        assertEquals(NluFixtureMatch.DIFFERENT,compare(listOf(rejected,dest),listOf(span("REJECTED_LOCATION","petralia sottana ma"),dest)))
    }
    @Test fun tagsAndActiveSpansMustBeExact() {
        assertEquals(NluFixtureMatch.DIFFERENT,compare(listOf(rejected,dest),listOf(full,dest),tags+"AVOID_HIGHWAYS"))
        assertEquals(NluFixtureMatch.DIFFERENT,compare(listOf(rejected,dest),listOf(full,dest.copy(role="WAYPOINT"))))
        assertEquals(NluFixtureMatch.DIFFERENT,compare(listOf(rejected,dest),listOf(dest)))
        assertEquals(NluFixtureMatch.DIFFERENT,compare(listOf(rejected,dest),listOf(full)))
        assertEquals(NluFixtureMatch.DIFFERENT,compare(listOf(rejected,dest),listOf(full,span("DESTINATION","sottana"))))
    }
    @Test fun aggregateGate() {
        assertTrue(NluFixtureParity.accepted(32,32,0,0))
        assertTrue(NluFixtureParity.accepted(32,31,1,0))
        assertFalse(NluFixtureParity.accepted(32,30,2,0))
        assertFalse(NluFixtureParity.accepted(32,31,0,1))
        assertFalse(NluFixtureParity.accepted(32,30,1,0))
        assertFalse(NluFixtureParity.accepted(0,0,0,0))
    }
}
