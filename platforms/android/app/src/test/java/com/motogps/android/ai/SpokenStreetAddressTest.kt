package com.motogps.android.ai

import com.motogps.android.viewmodel.PlaceSearchResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SpokenStreetAddressTest {
    private val cuneo = PlaceSearchResult("Corso Francia", "Corso Francia, 12100, Cuneo",
        "Cuneo, Piemonte, Italia", 44.37, 7.54)
    private fun intent(destination: String, waypoints: List<String> = emptyList()) =
        AiRouteIntent(destination, false, CurvyLevel.LOW, false, null, waypoints = waypoints)

    @Test fun qualifiedStreetFirstAvoidsUnnecessaryFallback() = runBlocking {
        val original = "corso Francia a  cuneo"
        val calls = mutableListOf<String>()
        val result = MotoAiRouteMapper.validateExplicitPlaces(intent(original)) { query, _ ->
            calls.add(query)
            // Exact qualified result must not trigger the original query.
            listOf(cuneo)
        }
        assertEquals(listOf("corso Francia, cuneo"), calls)
        assertEquals(cuneo, (result as AiPlaceValidation.Resolved).destination)
    }

    @Test fun originalValidResultWinsWhenQualificationDoesNotMatch() = runBlocking {
        val road = PlaceSearchResult("Via A Roma", "Via A Roma, Cuneo", "Cuneo, Piemonte", 44.37, 7.54)
        val calls = mutableListOf<String>()
        val result = MotoAiRouteMapper.validateExplicitPlaces(intent("Via A Roma")) { q, _ ->
            calls.add(q)
            listOf(road)
        }
        assertEquals(listOf("Via A Roma"), calls)
        assertEquals(road, (result as AiPlaceValidation.Resolved).destination)
    }

    @Test fun actualStreetWithInternalPrepositionStillWorks() = runBlocking {
        val road=PlaceSearchResult("Via Ponte a Elsa","Via Ponte a Elsa, Empoli",
            "Empoli, Toscana",43.7,10.9)
        val calls=mutableListOf<String>()
        val result=MotoAiRouteMapper.validateExplicitPlaces(intent("Via Ponte a Elsa")) { q,_ ->
            calls.add(q)
            if(q=="Via Ponte a Elsa") listOf(road) else emptyList()
        }
        assertEquals(listOf("Via Ponte, Elsa","Via Ponte a Elsa"),calls)
        assertEquals(road,(result as AiPlaceValidation.Resolved).destination)
    }

    @Test fun requiresExactStreetMunicipalityAndCivic() = runBlocking {
        val query = "Via Garibaldi 25 ad Alba"
        val correct = PlaceSearchResult("25", "Via Garibaldi 25, 12051 Alba",
            "12051 Alba, Piemonte, Italia", 44.70, 8.03, photonKind = "Indirizzo")
        val bad = listOf(
            correct.copy(address = "Via Garibaldi 26, 12051 Alba"),
            correct.copy(address = "Via Garibaldi, 12051 Alba"),
            correct.copy(address = "Via Garibaldi 25, 12042 Bra", displayArea = "Bra, Piemonte, Italia"),
            correct.copy(address = "Via Garibaldi 25, 12051 Alba", displayArea = "Bra, Alba, Piemonte"),
            correct.copy(address = "Via Giuseppe Garibaldi 25, 12051 Alba"),
            correct.copy(requiresRoadAccess = true),
            correct.copy(latitude = Double.NaN),
            correct.copy(photonKind = "Centro abitato")
        )
        for (wrong in bad) {
            val result = MotoAiRouteMapper.validateExplicitPlaces(intent(query)) { q, _ ->
                if (q == query) emptyList() else listOf(wrong)
            }
            assertTrue(wrong.toString(), result is AiPlaceValidation.DestinationNotFound)
        }
        val result = MotoAiRouteMapper.validateExplicitPlaces(intent(query)) { q, _ ->
            if (q == query) emptyList() else bad + correct
        }
        assertEquals(correct, (result as AiPlaceValidation.Resolved).destination)
    }

    @Test fun handlesWaypointAndFinalRouteWithSameValidation() = runBlocking {
        val city = PlaceSearchResult("Torino", "", "Piemonte", 45.07, 7.68)
        val input = intent("Torino", listOf("Corso Francia a Cuneo"))
        val calls = mutableListOf<Pair<String, Pair<Double, Double>?>>()
        val search: suspend (String, Pair<Double, Double>?) -> List<PlaceSearchResult> = { q, bias ->
            calls.add(q to bias)
            when (q) {
                "Corso Francia, Cuneo" -> listOf(cuneo)
                "Torino" -> listOf(city)
                else -> emptyList()
            }
        }
        val resolved = MotoAiRouteMapper.validateExplicitPlaces(input, searchPlace = search) as AiPlaceValidation.Resolved
        assertEquals(listOf(cuneo), resolved.waypoints)
        assertEquals(city, resolved.destination)
        assertEquals(cuneo.latitude to cuneo.longitude, calls.last().second)
        val plan = MotoAiRouteMapper.map(input).getOrThrow() as MappedAiRouteAction.DestinationRoutePlan
        val route = MotoAiRouteMapper.resolveDestinationPlan(plan, searchPlace = search).getOrThrow()
        assertEquals(listOf(cuneo), route.waypoints)
        assertEquals(city, route.destination)
    }

    @Test fun leavesUnqualifiedStreetsAndNonStreetQueriesAlone() {
        for (q in listOf("Via Leonardo da Vinci", "Via San Francesco d'Assisi", "Passo di Paperopoli",
            "Torino a Cuneo", "Via Roma, Alba", "Via Roma", "Via a Cuneo", "Via Roma a 25")) {
            assertNull(q, SpokenStreetAddress.parse(q))
        }
        assertEquals("Via Leonardo da Vinci, Alba", SpokenStreetAddress.parse("Via Leonardo da Vinci ad Alba")?.qualifiedQuery)
        assertEquals("Via San Francesco d'Assisi, Reggio Calabria",
            SpokenStreetAddress.parse("Via San Francesco d'Assisi a Reggio Calabria")?.qualifiedQuery)
    }
    @Test fun singleCivicSeparatesMunicipalityWithoutPreposition() = runBlocking {
        val address=PlaceSearchResult("Via delle Magnolie 24","Via delle Magnolie 24, Borgo San Dalmazzo","Borgo San Dalmazzo, Piemonte",44.39,7.82)
        val query="via delle magnolie 24 borgo san dalmazzo"
        assertEquals("via delle magnolie 24, borgo san dalmazzo",SpokenStreetAddress.parse(query)?.qualifiedQuery)
        val calls=mutableListOf<String>()
        val result=MotoAiRouteMapper.validateExplicitPlaces(intent(query)) { q,_ ->
            calls.add(q);listOf(address)
        }
        assertEquals(listOf("via delle magnolie 24, borgo san dalmazzo"),calls)
        assertEquals(address,(result as AiPlaceValidation.Resolved).destination)
        for(q in listOf("Via 4 Novembre Mondovì","Via Roma 4 5 Mondovì","Via Roma 4","Via Roma Mondovì"))
            assertNull(q,SpokenStreetAddress.parse(q))
    }
}
