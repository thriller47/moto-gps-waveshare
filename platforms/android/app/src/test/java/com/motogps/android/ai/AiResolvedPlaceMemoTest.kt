package com.motogps.android.ai

import com.motogps.android.diagnostics.AiPipelineTrace
import com.motogps.android.viewmodel.PlaceSearchResult
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test

class AiResolvedPlaceMemoTest {
    @Test fun validatedAddressReusedAcrossPreflightAndApply() = runBlocking {
        val intent=AiRouteIntent("Corso Nizza a Cuneo",false,CurvyLevel.LOW,false,null)
        val trace=AiPipelineTrace.newRequest("voice")
        val bias=44.4 to 7.5
        val place=PlaceSearchResult("Corso Nizza","Corso Nizza, Cuneo","Cuneo, Piemonte",44.38,7.53)
        var calls=0
        val lookup:suspend (String,Pair<Double,Double>?)->List<PlaceSearchResult> = { q,_ ->
            calls++
            assertEquals("Corso Nizza, Cuneo",q)
            listOf(place)
        }
        withContext(AiPipelineTrace.context(trace,"preflight")) {
            trace.setAnchor(bias)
            assertTrue(MotoAiRouteMapper.validateExplicitPlaces(intent,bias,lookup) is AiPlaceValidation.Resolved)
        }
        withContext(AiPipelineTrace.context(trace,"apply")) {
            val plan=MotoAiRouteMapper.map(intent).getOrThrow() as MappedAiRouteAction.DestinationRoutePlan
            val result=MotoAiRouteMapper.resolveDestinationPlan(plan,
                AiPipelineTrace.confirmationBias(44.40001 to 7.5),lookup).getOrThrow()
            assertEquals(place,result.destination)
            assertEquals(listOf(place),result.destinationCandidates)
        }
        assertEquals(1,calls)
        assertNull(AiPipelineTrace.newRequest("voice").cached(intent.destination!!,bias))
        assertEquals(45.0 to 7.5,trace.confirmationBias(45.0 to 7.5))
    }
}
