package com.motogps.android.viewmodel

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ExplorerWeatherTest {
    @Test fun loopPreservesArrivalTimeAndOrigin() {
        val shape = listOf(45.0 to 7.0, 45.1 to 7.0, 45.0 to 7.0)
        val samples = ExplorerWeather.sample(shape, 3600)
        assertTrue(samples.size in 3..21)
        assertEquals(0L, samples.first().elapsed)
        assertEquals(3600L, samples.last().elapsed)
        assertEquals(samples.first().lat, samples.last().lat, 0.000001)
        assertEquals(samples.first().lon, samples.last().lon, 0.000001)
        assertTrue(samples.last().km > 20)
        assertTrue(samples.zipWithNext().all { (a,b) -> a.elapsed < b.elapsed })
        assertTrue(ExplorerWeather.sample(emptyList(), 100).isEmpty())
    }

    @Test fun ordinaryRouteWithoutExplorerMetricsGetsWeatherPlan() {
        val route = JSONObject("""{"geometry_gcj02":[[7.0,45.0],[7.1,45.1],[7.2,45.2]]}""")
        val option = RouteOption("valhalla-0","Percorso Valhalla",30000,1800,emptyList(),route)
        assertNull(option.explorerMetrics)
        val plans = ExplorerWeather.plans(listOf(option))
        assertEquals(1, plans.size)
        assertEquals(option.name, plans.single().name)
        val samples = plans.single().samples
        assertTrue(samples.size >= 2)
        assertEquals(45.0,samples.first().lat,0.000001)
        assertEquals(45.2,samples.last().lat,0.000001)
        assertEquals(7.2,samples.last().lon,0.000001)
        assertEquals(1800L,samples.last().elapsed)
        assertEquals(3,ExplorerWeather.forecastDays(plans))
    }

    @Test fun longerRouteUsesBoundedSamplesAndExtendedForecast() {
        val samples = ExplorerWeather.sample(listOf(45.0 to 7.0,45.1 to 7.1), 3 * 86400L)
        assertEquals(21,samples.size)
        assertEquals(3 * 86400L,samples.last().elapsed)
        assertEquals(5,ExplorerWeather.forecastDays(listOf(ExplorerWeather.Plan("Lungo",samples))))
        assertTrue(ExplorerWeather.sample(listOf(45.0 to 7.0,45.1 to 7.1),7 * 86400L).isEmpty())
    }

    @Test fun serviceSamplingIncludesMiddleOfShortRoute() {
        val samples = ExplorerWeather.sample(listOf(45.0 to 7.0,45.01 to 7.0),60,minIntervals = 20)
        assertEquals(21,samples.size)
        assertEquals(30L,samples[10].elapsed)
        assertEquals(45.005,samples[10].lat,0.000001)
    }

    @Test fun routeDurationWarningUsesSecondsNotRoundedMinutes() {
        val route = RouteOption("id","Prova",1000,1201,emptyList(),JSONObject(),aiMaxDurationMin=20)
        assertTrue(route.exceedsAiDuration)
        assertFalse(route.copy(durationSeconds=1200).exceedsAiDuration)
        assertFalse(route.copy(aiMaxDurationMin=null).exceedsAiDuration)
    }

    @Test fun precedingHourAndMissingForecastAreHandled() {
        val location = JSONObject("""{"hourly":{"time":[3600,7200],"temperature_2m":[10,12],
            "precipitation_probability":[20,80],"precipitation":[0,3],"wind_speed_10m":[10,20],
            "wind_gusts_10m":[15,30],"wind_direction_10m":[90,180],"weather_code":[0,61]}}""")
        assertEquals(20.0, ExplorerWeather.reading(location,3600)!!.probability,0.0)
        assertEquals(80.0, ExplorerWeather.reading(location,3601)!!.probability,0.0)
        assertNull(ExplorerWeather.reading(location,7201))
        location.getJSONObject("hourly").getJSONArray("wind_gusts_10m").put(1,JSONObject.NULL)
        assertNull(ExplorerWeather.reading(location,3601))
    }

    @Test fun warningsUseIndividualSamplesAndThresholds() {
        val sample = ExplorerWeather.Sample(45.0,7.0,0.0,0)
        fun p(vararg readings: ExplorerWeather.Reading) = ExplorerWeather.Profile("A",
            readings.map { ExplorerWeather.Point(sample,0,it) })
        fun r(t: Double, precipitation: Double = 0.0, gust: Double = 0.0, code: Int = 0) =
            ExplorerWeather.Reading(t,20.0,precipitation,5.0,gust,90.0,code)
        assertTrue(p(r(0.0)).warnings.containsAll(setOf(
            ExplorerWeather.Warning.ICE, ExplorerWeather.Warning.COLD)))
        assertFalse(ExplorerWeather.Warning.COLD_PRECIPITATION in p(r(1.0),r(15.0,1.0)).warnings)
        assertTrue(ExplorerWeather.Warning.COLD_PRECIPITATION in p(r(3.0,0.1)).warnings)
        assertTrue(ExplorerWeather.Warning.WIND in p(r(5.0,gust=40.0)).warnings)
        assertTrue(ExplorerWeather.Warning.STORM in p(r(10.0,code=95)).warnings)
        assertTrue(ExplorerWeather.Warning.SNOW in p(r(1.0,code=71)).warnings)
        assertTrue(ExplorerWeather.Warning.FREEZING_PRECIPITATION in p(r(1.0,code=66)).warnings)
        assertTrue(p(r(5.0,gust=39.9)).warnings.isEmpty())
    }

    @Test fun incompleteOrTiedProfilesDoNotGetRecommendation() {
        val s = ExplorerWeather.Sample(45.0,7.0,0.0,0)
        fun p(prob: Double?) = ExplorerWeather.Profile("A", listOf(ExplorerWeather.Point(s,0,
            prob?.let { ExplorerWeather.Reading(10.0,it,0.0,5.0,10.0,90.0,0) })))
        assertEquals(1, ExplorerWeather.leastPrecipitation(listOf(p(70.0),p(10.0))))
        assertNull(ExplorerWeather.leastPrecipitation(listOf(p(10.0),p(10.0))))
        assertNull(ExplorerWeather.leastPrecipitation(listOf(p(10.0),p(null))))
    }
}
