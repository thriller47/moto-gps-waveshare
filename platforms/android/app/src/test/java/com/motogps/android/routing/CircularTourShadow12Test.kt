package com.motogps.android.routing

import org.junit.Test

class CircularTourShadow12Test {
    // Synthetic example near a coast; no assertion about actual road access.
    private val origin=44.5 to 8.0
    private val compulsory=44.1 to 8.2
    private val mandatory=listOf(compulsory)

    @Test fun alternativesKeepMandatoryAndChangeOnlyAutomaticPoint() {
        val original=CircularTourPlanner.planStops(origin.first,origin.second,128,0,mandatory)
        val alternatives=CircularTourPlanner.singleStopAlternatives(origin.first,origin.second,128,0,mandatory)
        check(alternatives.size==2 && (listOf(original)+alternatives).distinct().size==3)
        check(alternatives.all { it.size==2 && it.first()==compulsory })
        check(original[1].second>compulsory.second && alternatives[0][1].second<compulsory.second)
        check(CircularTourPlanner.singleStopAlternatives(origin.first,origin.second,128,0,emptyList()).isEmpty())
        check(CircularTourPlanner.singleStopAlternatives(origin.first,origin.second,128,0,mandatory+origin).isEmpty())
    }

    @Test fun onlyExactAutomaticStopFailureCanRetry() {
        val stops=CircularTourPlanner.planStops(origin.first,origin.second,128,0,mandatory)
        check(CircularTourPlanner.isAutomaticAccessFailure(stops,1,2,stops[1]))
        check(!CircularTourPlanner.isAutomaticAccessFailure(stops,1,1,stops[0]))
        check(!CircularTourPlanner.isAutomaticAccessFailure(stops,1,0,origin))
        check(!CircularTourPlanner.isAutomaticAccessFailure(stops,1,3,origin))
        check(!CircularTourPlanner.isAutomaticAccessFailure(stops,1,2,stops[0]))
    }
}
