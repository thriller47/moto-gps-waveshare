package com.motogps.android.ai

import com.motogps.android.viewmodel.ExplorerWeather
import org.junit.Assert.*
import org.junit.Test

class MotoAiRouteParserTest {
    @Test fun parsesCleanRoundTripJson() {
        val raw = """
            {"destination":null,"avoid_highways":true,"curvy_level":"high","is_round_trip":true,"max_duration_min":120}
        """.trimIndent()

        val result = MotoAiRouteParser.parse(raw)
        assertTrue(result.isSuccess)
        val intent = result.getOrThrow()
        assertNull(intent.destination)
        assertNull(intent.transcript)
        assertTrue(intent.avoidHighways)
        assertEquals(CurvyLevel.HIGH, intent.curvyLevel)
        assertTrue(intent.isRoundTrip)
        assertEquals(120, intent.maxDurationMin)
        assertTrue(intent.waypoints.isEmpty())
        assertFalse(intent.preferHairpins)
        assertTrue(intent.asphaltOnly)
        assertTrue(intent.touristCategories.isEmpty())
        assertFalse(intent.avoidBadWeather)
        assertNull(intent.poiCategory)
        assertNull(intent.poiStopLocation)
    }

    @Test fun parsesOptionalVoiceTranscriptAlongsideRouteFields() {
        val raw = """
            {"transcript":"  Andiamo a Torino passando da Asti e Alba  ","destination":"Torino","waypoints":["Asti","Alba"],"avoidHighways":true,"curvyLevel":"MEDIUM","isRoundTrip":false,"maxDurationMin":null,"avoidBadWeather":false}
        """.trimIndent()

        val result = MotoAiRouteParser.parse(raw)
        assertTrue(result.isSuccess)
        val intent = result.getOrThrow()
        assertEquals("Andiamo a Torino passando da Asti e Alba", intent.transcript)
        assertEquals("Torino", intent.destination)
        assertEquals(listOf("Asti", "Alba"), intent.waypoints)
    }

    @Test fun stripsMarkdownFencesAndSurroundingProse() {
        val raw = """
            Ecco i parametri estratti per il tuo giro:
            ```json
            {
              "destination": "Passo dello Stelvio",
              "avoid_highways": true,
              "curvy_level": "HIGH",
              "is_round_trip": false,
              "max_duration_min": null
            }
            ```
            Buona strada!
        """.trimIndent()

        val result = MotoAiRouteParser.parse(raw)
        assertTrue(result.isSuccess)
        val intent = result.getOrThrow()
        assertEquals("Passo dello Stelvio", intent.destination)
        assertTrue(intent.avoidHighways)
        assertEquals(CurvyLevel.HIGH, intent.curvyLevel)
        assertFalse(intent.isRoundTrip)
        assertNull(intent.maxDurationMin)
        assertTrue(intent.waypoints.isEmpty())
        assertFalse(intent.avoidBadWeather)
    }

    @Test fun parsesAndDefensivelyNormalizesWaypoints() {
        val raw = """
            {"destination":"Torino","waypoints":[" Asti ; Alba ; alba -> Bra ", null, "", "   ", "torino"],"avoidHighways":true,"curvyLevel":"MEDIUM","isRoundTrip":false,"maxDurationMin":null}
        """.trimIndent()

        val result = MotoAiRouteParser.parse(raw)
        assertTrue(result.isSuccess)
        val intent = result.getOrThrow()
        assertEquals("Torino", intent.destination)
        assertEquals(listOf("Asti", "Alba", "Bra"), intent.waypoints)
        assertTrue(intent.avoidHighways)
        assertEquals(CurvyLevel.MEDIUM, intent.curvyLevel)
        assertFalse(intent.isRoundTrip)
        assertNull(intent.maxDurationMin)
        assertFalse(intent.avoidBadWeather)
    }

    @Test fun preservesCommasInsideStreetAddressWaypointsAndDifferentCitiesWithHouseNumber() {
        val sameCityRaw = """
            {"destination":"Via Ripe, Mondovì","waypoints":["Via Venezia, Mondovì"],"avoidHighways":false,"curvyLevel":"LOW","isRoundTrip":false,"maxDurationMin":null}
        """.trimIndent()
        val sameCity = MotoAiRouteParser.parse(sameCityRaw).getOrThrow()
        assertEquals("Via Ripe, Mondovì", sameCity.destination)
        assertEquals(listOf("Via Venezia, Mondovì"), sameCity.waypoints)

        val differentCitiesRaw = """
            {"destination":"Corso Francia 12, Torino","waypoints":["Piazza Galimberti, Cuneo"],"avoidHighways":false,"curvyLevel":"LOW","isRoundTrip":false,"maxDurationMin":null}
        """.trimIndent()
        val differentCities = MotoAiRouteParser.parse(differentCitiesRaw).getOrThrow()
        assertEquals("Corso Francia 12, Torino", differentCities.destination)
        assertEquals(listOf("Piazza Galimberti, Cuneo"), differentCities.waypoints)
    }

    @Test fun preservesViaAsTownPrepositionWithoutStreetPrefix() {
        val rawStt = "Portami a Torino via Alba"
        val raw = """
            {"transcript":"Portami a Torino via Alba","destination":"Torino","waypoints":["Alba"],"avoidHighways":false,"curvyLevel":"LOW","isRoundTrip":false,"maxDurationMin":null}
        """.trimIndent()
        val intent = MotoAiRouteParser.parse(raw, rawSttTranscript = rawStt).getOrThrow()
        assertEquals(rawStt, intent.rawSttTranscript)
        assertEquals(rawStt, intent.transcript)
        assertEquals("Torino", intent.destination)
        assertEquals(listOf("Alba"), intent.waypoints)
    }

    @Test fun regressionRealVoiceFailuresPreserveRawSttAndRepairDegradedAddresses() {
        // Caso 1: "Andiamo in via ripe a Mondovì passando da via Venezia a Mondovì"
        // Gemma ha prodotto destination="Mondovì", waypoints=["Venezia", "Mondovì"]
        val case1RawStt = "Andiamo in via ripe a Mondovì passando da via Venezia a Mondovì"
        val case1GemmaJson = """
            {"transcript":"Andiamo in via ripe a Mondovì passando da via Venezia a Mondovì","destination":"Mondovì","waypoints":["Venezia","Mondovì"],"avoidHighways":false,"curvyLevel":"LOW","isRoundTrip":false}
        """.trimIndent()
        val case1Intent = MotoAiRouteParser.parse(case1GemmaJson, rawSttTranscript = case1RawStt).getOrThrow()
        assertEquals(case1RawStt, case1Intent.rawSttTranscript)
        assertEquals(case1RawStt, case1Intent.transcript)
        assertEquals("Via Ripe, Mondovì", case1Intent.destination)
        assertEquals(listOf("Via Venezia, Mondovì"), case1Intent.waypoints)

        // Caso 2: "Andiamo a via Venezia Mondovì passando da via Ripe Mondovì"
        // Gemma ha alterato transcript perdendo "Mondovì" e ha prodotto destination="Venezia", waypoints=["Via Mondovì", "Via Ripa"]
        val case2RawStt = "Andiamo a via Venezia Mondovì passando da via Ripe Mondovì"
        val case2GemmaJson = """
            {"transcript":"Andiamo a via Venezia passando da via Ripa","destination":"Venezia","waypoints":["Via Mondovì","Via Ripa"],"avoidHighways":false,"curvyLevel":"LOW","isRoundTrip":false}
        """.trimIndent()
        val case2Intent = MotoAiRouteParser.parse(case2GemmaJson, rawSttTranscript = case2RawStt).getOrThrow()
        assertEquals(case2RawStt, case2Intent.rawSttTranscript)
        assertEquals(case2RawStt, case2Intent.transcript)
        assertEquals("Via Venezia, Mondovì", case2Intent.destination)
        assertEquals(listOf("Via Ripe, Mondovì"), case2Intent.waypoints)

        // Indirizzi in comuni diversi con civico e piazza/corso senza preposizione "a"
        val case3RawStt = "Portami in Corso Francia 12 a Torino passando da Piazza Galimberti Cuneo"
        val case3GemmaJson = """
            {"transcript":"Portami in Corso Francia 12 passando da Piazza Galimberti","destination":"Torino","waypoints":["Galimberti"],"avoidHighways":false,"curvyLevel":"LOW","isRoundTrip":false}
        """.trimIndent()
        val case3Intent = MotoAiRouteParser.parse(case3GemmaJson, rawSttTranscript = case3RawStt).getOrThrow()
        assertEquals(case3RawStt, case3Intent.rawSttTranscript)
        assertEquals(case3RawStt, case3Intent.transcript)
        assertEquals("Corso Francia 12, Torino", case3Intent.destination)
        assertEquals(listOf("Piazza Galimberti, Cuneo"), case3Intent.waypoints)

        // Guardrail: se in rawSttTranscript non ci sono prefissi stradali, non toccare i toponimi corretti da Gemma
        val phoneticRawStt = "Portami a domo ossola"
        val phoneticGemmaJson = """
            {"transcript":"Portami a Domodossola","destination":"Domodossola","waypoints":[]}
        """.trimIndent()
        val phoneticIntent = MotoAiRouteParser.parse(phoneticGemmaJson, rawSttTranscript = phoneticRawStt).getOrThrow()
        assertEquals(phoneticRawStt, phoneticIntent.rawSttTranscript)
        assertEquals(phoneticRawStt, phoneticIntent.transcript)
        assertEquals("Domodossola", phoneticIntent.destination)
        assertTrue(phoneticIntent.waypoints.isEmpty())
    }

    @Test fun regressionRealignsTruncatedProperNamesWithoutBreakingSplitWordCorrections() {
        val rawStt = "Andiamo a Cuneo passando da via Ripe Mondovì"
        val gemmaJson = """
            {"transcript":"Andiamo a Cuneo passando da via Ripe Mondovì","destination":"Cune","waypoints":["Via Ripe, Mondì"],"avoidHighways":false,"curvyLevel":"LOW","isRoundTrip":false}
        """.trimIndent()

        val intent = MotoAiRouteParser.parse(gemmaJson, rawSttTranscript = rawStt).getOrThrow()
        assertEquals("Cuneo", intent.destination)
        assertEquals(listOf("Via Ripe, Mondovì"), intent.waypoints)

        val splitWordRawStt = "Portami a domo ossola"
        val splitWordGemmaJson = """
            {"transcript":"Portami a Domodossola","destination":"Domodossola","waypoints":[],"avoidHighways":false,"curvyLevel":"LOW","isRoundTrip":false}
        """.trimIndent()

        val splitWordIntent = MotoAiRouteParser.parse(
            splitWordGemmaJson,
            rawSttTranscript = splitWordRawStt
        ).getOrThrow()
        assertEquals("Domodossola", splitWordIntent.destination)
        assertTrue(splitWordIntent.waypoints.isEmpty())
    }

    @Test fun parsesAndWhitelistsDnaRoutingAndTouristFields() {
        val raw = """
            {
              "destination": null,
              "waypoints": [],
              "avoidHighways": true,
              "curvyLevel": "HIGH",
              "isRoundTrip": true,
              "maxDurationMin": 120,
              "preferHairpins": true,
              "asphaltOnly": false,
              "touristCategories": ["Belvedere", "terme naturali", "ristorante", "CASCATA", "belvedere", "invalid"]
            }
        """.trimIndent()

        val result = MotoAiRouteParser.parse(raw)
        assertTrue(result.isSuccess)
        val intent = result.getOrThrow()
        assertTrue(intent.preferHairpins)
        assertFalse(intent.asphaltOnly)
        assertEquals(listOf("belvedere", "terme_naturali", "cascata"), intent.touristCategories)
        assertFalse(intent.avoidBadWeather)
    }

    @Test fun parsesAvoidBadWeatherAndLegacyAvoidRainFallback() {
        val primaryRaw = """
            {"destination":null,"waypoints":[],"avoidHighways":true,"curvyLevel":"HIGH","isRoundTrip":true,"maxDurationMin":120,"avoidBadWeather":true}
        """.trimIndent()
        val primaryResult = MotoAiRouteParser.parse(primaryRaw)
        assertTrue(primaryResult.isSuccess)
        assertTrue(primaryResult.getOrThrow().avoidBadWeather)

        val snakeBadWeatherRaw = """
            {"destination":null,"is_round_trip":true,"avoid_bad_weather":"true"}
        """.trimIndent()
        assertTrue(MotoAiRouteParser.parse(snakeBadWeatherRaw).getOrThrow().avoidBadWeather)

        val legacyAvoidRainRaw = """
            {"destination":null,"is_round_trip":true,"avoidRain":true}
        """.trimIndent()
        assertTrue(MotoAiRouteParser.parse(legacyAvoidRainRaw).getOrThrow().avoidBadWeather)
    }

    @Test fun classifiesMotorcycleWeatherRisksForRainSnowFreezingWindAndFog() {
        val clear = ExplorerWeather.Reading(
            temperature = 18.0, probability = 10.0, precipitation = 0.0,
            wind = 12.0, gust = 20.0, direction = 180.0, code = 1, snowfall = 0.0
        )
        assertEquals(ExplorerWeather.RiskLevel.NONE, ExplorerWeather.assessReadingRisk(clear).riskLevel)

        val fog = clear.copy(code = 45)
        val fogRisk = ExplorerWeather.assessReadingRisk(fog)
        assertEquals(ExplorerWeather.RiskLevel.MEDIUM, fogRisk.riskLevel)
        assertEquals("Attenzione: nebbia fitta", fogRisk.warningLabel)

        val rain = clear.copy(probability = 45.0, precipitation = 0.1, code = 61)
        val rainRisk = ExplorerWeather.assessReadingRisk(rain)
        assertEquals(ExplorerWeather.RiskLevel.HIGH, rainRisk.riskLevel)
        assertTrue(rainRisk.warningLabel!!.contains("pioggia", ignoreCase = true))

        val windGusts = clear.copy(wind = 30.0, gust = 48.0, code = 2)
        val windRisk = ExplorerWeather.assessReadingRisk(windGusts)
        assertEquals(ExplorerWeather.RiskLevel.HIGH, windRisk.riskLevel)
        assertEquals("Attenzione: vento forte (48 km/h)", windRisk.warningLabel)

        val freezingCold = clear.copy(temperature = 1.0, code = 2)
        val iceRisk = ExplorerWeather.assessReadingRisk(freezingCold)
        assertEquals(ExplorerWeather.RiskLevel.CRITICAL, iceRisk.riskLevel)
        assertEquals("Rischio ghiaccio (1°C)", iceRisk.warningLabel)

        val snow = clear.copy(temperature = 0.0, code = 73, snowfall = 1.5)
        val snowRisk = ExplorerWeather.assessReadingRisk(snow)
        assertEquals(ExplorerWeather.RiskLevel.CRITICAL, snowRisk.riskLevel)
        assertEquals("Rischio neve (0°C)", snowRisk.warningLabel)
        assertTrue(snowRisk.riskScore > windRisk.riskScore)
        assertTrue(rainRisk.riskScore > fogRisk.riskScore)

        val window = ExplorerWeather.assessWindowRisk(listOf(clear, fog, freezingCold))
        assertEquals(ExplorerWeather.RiskLevel.CRITICAL, window.riskLevel)
        assertEquals("Rischio ghiaccio (1°C)", window.warningLabel)

        val manualSummary = ExplorerWeather.buildManualBriefingInput(clear, windGusts, freezingCold)
        assertTrue(manualSummary.contains("Tmin 1°C"))
        assertTrue(manualSummary.contains("raffiche max 48 km/h"))
        assertTrue(manualSummary.contains("neve=no"))
        assertTrue(manualSummary.contains("nebbia=no"))
    }

    @Test fun parsesValidLevel2CopilotSelectionAndFiltersUnknownIds() {
        val validIds = setOf("R1", "R2", "T1", "T2")
        val raw = """
            ```json
            {
              "selectedDnaIds": ["r1", "UNKNOWN_ID", "T1", "R1"],
              "copilotNote": "Due tratti guidati tra tornanti e un belvedere panoramico."
            }
            ```
        """.trimIndent()

        val result = MotoAiRouteParser.parseCopilotSelection(raw, validIds)
        assertTrue(result.isSuccess)
        val choice = result.getOrThrow()
        assertEquals(listOf("R1", "T1"), choice.selectedDnaIds)
        assertEquals("Due tratti guidati tra tornanti e un belvedere panoramico.", choice.copilotNote)
    }

    @Test fun rejectsInvalidCopilotSelectionForSafeLevel1Fallback() {
        val validIds = setOf("R1", "T1")
        assertTrue(
            MotoAiRouteParser.parseCopilotSelection("non è un json valido", validIds).isFailure
        )
        assertTrue(
            MotoAiRouteParser.parseCopilotSelection("{malformed", validIds).isFailure
        )
        assertTrue(
            MotoAiRouteParser.parseCopilotSelection(
                """{"selectedDnaIds": ["X99", "Z2"], "copilotNote": "Note"}""",
                validIds
            ).isFailure
        )
        assertTrue(
            MotoAiRouteParser.parseCopilotSelection(
                """{"selectedDnaIds": [], "copilotNote": "Note"}""",
                validIds
            ).isFailure
        )
    }

    @Test fun appliesSafeDefaultsWhenOptionalFieldsAreMissingOrNull() {
        val raw = """{"destination": "  Torino  ", "curvy_level": null}"""

        val result = MotoAiRouteParser.parse(raw)
        assertTrue(result.isSuccess)
        val intent = result.getOrThrow()
        assertEquals("Torino", intent.destination)
        assertFalse(intent.avoidHighways)
        assertEquals(CurvyLevel.MEDIUM, intent.curvyLevel)
        assertFalse(intent.isRoundTrip)
        assertNull(intent.maxDurationMin)
        assertTrue(intent.waypoints.isEmpty())
        assertFalse(intent.preferHairpins)
        assertTrue(intent.asphaltOnly)
        assertTrue(intent.touristCategories.isEmpty())
        assertFalse(intent.avoidBadWeather)
        assertNull(intent.poiCategory)
        assertNull(intent.poiStopLocation)
    }

    @Test fun parsesAllWhitelistedPhotonPoiCategoriesAndExamples() {
        for (category in MotoAiRouteParser.VALID_POI_CATEGORIES) {
            val parsed = MotoAiRouteParser.parse("""{"destination":null,"poiCategory":"$category"}""").getOrThrow()
            assertEquals(category, parsed.poiCategory)
        }

        val nearbyRestaurant = MotoAiRouteParser.parse(
            """{"destination":null,"waypoints":[],"avoidHighways":false,"curvyLevel":"LOW","isRoundTrip":false,"maxDurationMin":null,"preferHairpins":false,"asphaltOnly":true,"touristCategories":[],"avoidBadWeather":false,"poiCategory":"restaurant"}"""
        ).getOrThrow()
        assertNull(nearbyRestaurant.destination)
        assertFalse(nearbyRestaurant.isRoundTrip)
        assertEquals("restaurant", nearbyRestaurant.poiCategory)

        val implicitFuelReserve = MotoAiRouteParser.parse(
            """{"destination":null,"waypoints":[],"avoidHighways":false,"curvyLevel":"LOW","isRoundTrip":false,"maxDurationMin":null,"preferHairpins":false,"asphaltOnly":true,"touristCategories":[],"avoidBadWeather":false,"poiCategory":"fuel"}"""
        ).getOrThrow()
        assertNull(implicitFuelReserve.destination)
        assertFalse(implicitFuelReserve.isRoundTrip)
        assertEquals("fuel", implicitFuelReserve.poiCategory)

        val fuelNearAsti = MotoAiRouteParser.parse(
            """{"destination":"Asti","waypoints":[],"avoidHighways":false,"curvyLevel":"LOW","isRoundTrip":false,"maxDurationMin":null,"preferHairpins":false,"asphaltOnly":true,"touristCategories":[],"avoidBadWeather":false,"poiCategory":"fuel"}"""
        ).getOrThrow()
        assertEquals("Asti", fuelNearAsti.destination)
        assertEquals("fuel", fuelNearAsti.poiCategory)

        val snakeAlias = MotoAiRouteParser.parse(
            """{"destination":null,"poi_category":"  FUEL  "}"""
        ).getOrThrow()
        assertEquals("fuel", snakeAlias.poiCategory)
    }

    @Test fun parsesIntermediatePoiStopMidpointAndFossanoDistinguishingDirectSearch() {
        val midpointRaw = """
            {"destination":"Torino","waypoints":[],"avoidHighways":false,"curvyLevel":"LOW","isRoundTrip":false,"maxDurationMin":null,"preferHairpins":false,"asphaltOnly":true,"touristCategories":[],"avoidBadWeather":false,"poiCategory":"restaurant","poiStopLocation":"MIDPOINT"}
        """.trimIndent()
        val midpoint = MotoAiRouteParser.parse(midpointRaw).getOrThrow()
        assertEquals("Torino", midpoint.destination)
        assertEquals("restaurant", midpoint.poiCategory)
        assertEquals("MIDPOINT", midpoint.poiStopLocation)
        assertTrue(midpoint.isIntermediatePoiStop)
        assertTrue(midpoint.serviceAlongRoute)

        val italianAliasRaw = """
            {"destination":"Torino","poiCategory":"restaurant","poi_stop_location":"a metà strada"}
        """.trimIndent()
        val alias = MotoAiRouteParser.parse(italianAliasRaw).getOrThrow()
        assertEquals("MIDPOINT", alias.poiStopLocation)
        assertTrue(alias.isIntermediatePoiStop)

        val fossanoRaw = """
            {"destination":"Torino","waypoints":["Fossano"],"avoidHighways":false,"curvyLevel":"LOW","isRoundTrip":false,"maxDurationMin":null,"preferHairpins":false,"asphaltOnly":true,"touristCategories":[],"avoidBadWeather":false,"poiCategory":"restaurant","poiStopLocation":"Fossano"}
        """.trimIndent()
        val fossano = MotoAiRouteParser.parse(fossanoRaw).getOrThrow()
        assertEquals("Torino", fossano.destination)
        assertEquals(listOf("Fossano"), fossano.waypoints)
        assertEquals("Fossano", fossano.poiStopLocation)
        assertTrue(fossano.isIntermediatePoiStop)
        assertTrue(fossano.serviceAlongRoute)

        val missingStopLocWithWaypoint = MotoAiRouteParser.parse(
            """{"destination":"Torino","waypoints":["Fossano"],"poiCategory":"restaurant","poiStopLocation":null}"""
        ).getOrThrow()
        assertTrue(missingStopLocWithWaypoint.isIntermediatePoiStop)
        assertNull(missingStopLocWithWaypoint.poiStopLocation)

        val directTorinoRaw = """
            {"destination":"Torino","waypoints":[],"poiCategory":"restaurant","poiStopLocation":null}
        """.trimIndent()
        val directTorino = MotoAiRouteParser.parse(directTorinoRaw).getOrThrow()
        assertEquals("Torino", directTorino.destination)
        assertEquals("restaurant", directTorino.poiCategory)
        assertNull(directTorino.poiStopLocation)
        assertFalse(directTorino.isIntermediatePoiStop)
        assertFalse(directTorino.deferredService)
    }

    @Test fun parsesRoundTripWithMidpointCoffeeStopAndNamedStop() {
        val midpointLoopRaw = """
            {"destination":null,"waypoints":[],"avoidHighways":true,"curvyLevel":"HIGH","isRoundTrip":true,"maxDurationMin":120,"preferHairpins":false,"asphaltOnly":true,"touristCategories":[],"avoidBadWeather":false,"poiCategory":"cafe","poiStopLocation":"MIDPOINT"}
        """.trimIndent()
        val midpointLoop = MotoAiRouteParser.parse(midpointLoopRaw).getOrThrow()
        assertNull(midpointLoop.destination)
        assertTrue(midpointLoop.isRoundTrip)
        assertTrue(midpointLoop.avoidHighways)
        assertEquals(CurvyLevel.HIGH, midpointLoop.curvyLevel)
        assertEquals(120, midpointLoop.maxDurationMin)
        assertEquals("cafe", midpointLoop.poiCategory)
        assertEquals("MIDPOINT", midpointLoop.poiStopLocation)
        assertTrue(midpointLoop.isRoundTripPoiStop)
        assertTrue(midpointLoop.deferredService)
        assertTrue(midpointLoop.serviceAlongRoute)
        assertTrue(midpointLoop.hasRouteTarget)
        assertEquals("MIDPOINT", MotoAiRouteMapper.effectivePoiStopLocation(midpointLoop))

        val namedTownLoopRaw = """
            {"destination":null,"waypoints":["Alba"],"avoidHighways":true,"curvyLevel":"HIGH","isRoundTrip":true,"maxDurationMin":120,"poiCategory":"restaurant","poiStopLocation":"Alba","serviceAlongRoute":true}
        """.trimIndent()
        val namedTownLoop = MotoAiRouteParser.parse(namedTownLoopRaw).getOrThrow()
        assertNull(namedTownLoop.destination)
        assertTrue(namedTownLoop.isRoundTrip)
        assertEquals(listOf("Alba"), namedTownLoop.waypoints)
        assertEquals("restaurant", namedTownLoop.poiCategory)
        assertEquals("Alba", namedTownLoop.poiStopLocation)
        assertTrue(namedTownLoop.isRoundTripPoiStop)
        assertTrue(namedTownLoop.serviceAlongRoute)
        assertEquals("Alba", MotoAiRouteMapper.effectivePoiStopLocation(namedTownLoop))
    }

    @Test fun parsesPointToPointHighwayThresholdWithMaxDurationMin() {
        val raw = """
            {"destination":"Torino","waypoints":[],"avoidHighways":true,"curvyLevel":"LOW","isRoundTrip":false,"maxDurationMin":20,"preferHairpins":false,"asphaltOnly":true,"touristCategories":[],"avoidBadWeather":false,"poiCategory":null,"poiStopLocation":null}
        """.trimIndent()

        val result = MotoAiRouteParser.parse(raw)
        assertTrue(result.isSuccess)
        val intent = result.getOrThrow()
        assertEquals("Torino", intent.destination)
        assertTrue(intent.avoidHighways)
        assertEquals(CurvyLevel.LOW, intent.curvyLevel)
        assertFalse(intent.isRoundTrip)
        assertEquals(20, intent.maxDurationMin)
        assertTrue(intent.supportsHighwayComparison)
        assertTrue(intent.hasRouteTarget)

        assertFalse(intent.copy(maxDurationMin = null).supportsHighwayComparison)
        assertFalse(intent.copy(isRoundTrip = true, destination = null).supportsHighwayComparison)
        assertFalse(intent.copy(avoidHighways = false).supportsHighwayComparison)
    }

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

        val touristOnly = MotoAiRouteParser.parse(
            """{"destination":null,"poiCategory":"belvedere","touristCategories":["belvedere"]}"""
        ).getOrThrow()
        assertNull(touristOnly.poiCategory)
        assertEquals(listOf("belvedere"), touristOnly.touristCategories)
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
        val empty = MotoAiRouteParser.parse("""{"avoidBadWeather":true}""").getOrThrow()
        assertFalse(empty.hasRouteTarget)
        val refusal = MotoAiRouteParser.parse("""{"destination":"Torino","noAction":true}""").getOrThrow()
        assertFalse(refusal.hasRouteTarget)
        val named = MotoAiRouteParser.parse("""{"destination":"Asti","poiCategory":"hotel"}""").getOrThrow()
        assertTrue(named.hasRouteTarget)
        assertFalse(named.deferredService)
        val along = MotoAiRouteParser.parse("""{"destination":"Alba","poiCategory":"restaurant","serviceAlongRoute":true}""").getOrThrow()
        assertTrue(along.deferredService)
        assertEquals("MIDPOINT", along.poiStopLocation)
        val loop = MotoAiRouteParser.parse("""{"isRoundTrip":true,"poiCategory":"restaurant"}""").getOrThrow()
        assertTrue(loop.deferredService)
    }

    @Test fun recoversExplicitNamedServiceWithoutUsingGps() {
        val wrong = MotoAiRouteParser.parse("""{"poiCategory":"restaurant"}""").getOrThrow()
        for (request in listOf("Cercami un ristorante ad Asti", "un ristorante ad asti", "Trova un hotel ad Asti")) {
            val repaired = MotoAiRouteParser.repairExplicitService(wrong, request)
            assertTrue(repaired.destination.equals("Asti", ignoreCase = true))
            assertFalse(repaired.deferredService)
            assertNull(repaired.poiStopLocation)
            assertFalse(repaired.isRoundTrip)
        }
        val torinoRepaired = MotoAiRouteParser.repairExplicitService(wrong, "un ristorante a Torino")
        assertTrue(torinoRepaired.destination.equals("Torino", ignoreCase = true))
        assertEquals("restaurant", torinoRepaired.poiCategory)
        assertFalse(torinoRepaired.deferredService)
        assertNull(torinoRepaired.poiStopLocation)
        assertFalse(torinoRepaired.isRoundTrip)

        val missingCategory = MotoAiRouteParser.parse("""{"destination":null,"poiCategory":null}""").getOrThrow()
        val hotel = MotoAiRouteParser.repairExplicitService(missingCategory, "Un hotel ad Asti")
        assertEquals("hotel", hotel.poiCategory)
        assertEquals("Asti", hotel.destination)
        assertEquals(wrong, MotoAiRouteParser.repairExplicitService(wrong, "Non voglio un ristorante ad Asti"))
        assertEquals(wrong, MotoAiRouteParser.repairExplicitService(wrong, "Un ristorante vicino a me"))
    }

    @Test fun preservesSttCorrectedPlaceNameAndTranscript() {
        val raw = """
            {"transcript":"Portami a Domodossola","destination":"Domodossola","waypoints":[],"avoidHighways":true,"curvyLevel":"MEDIUM","isRoundTrip":false,"poiCategory":null}
        """.trimIndent()
        val parsed = MotoAiRouteParser.parse(raw).getOrThrow()
        assertEquals("Portami a Domodossola", parsed.transcript)
        assertEquals("Domodossola", parsed.destination)
        assertTrue(parsed.hasRouteTarget)
    }

    @Test fun repairExplicitServiceNeverOverwritesGemmaPhoneticOrExtractedFields() {
        val gemmaFixedNamed = MotoAiRouteParser.parse(
            """{"destination":"Domodossola","poiCategory":"restaurant"}"""
        ).getOrThrow()
        val preservedDirect = MotoAiRouteParser.repairExplicitService(
            gemmaFixedNamed,
            "un ristorante a domo ossola"
        )
        assertEquals("Domodossola", preservedDirect.destination)
        assertEquals("restaurant", preservedDirect.poiCategory)

        val gemmaPartialMissingCategory = MotoAiRouteParser.parse(
            """{"destination":"Domodossola","poiCategory":null}"""
        ).getOrThrow()
        val filledCategoryOnly = MotoAiRouteParser.repairExplicitService(
            gemmaPartialMissingCategory,
            "un ristorante a domo ossola"
        )
        assertEquals("Domodossola", filledCategoryOnly.destination)
        assertEquals("restaurant", filledCategoryOnly.poiCategory)

        val gemmaWithCustomStop = MotoAiRouteParser.parse(
            """{"destination":"Domodossola","waypoints":["Ornavasso"],"poiCategory":"restaurant","poiStopLocation":"Ornavasso"}"""
        ).getOrThrow()
        val preservedStop = MotoAiRouteParser.repairExplicitService(
            gemmaWithCustomStop,
            "un ristorante a domo ossola"
        )
        assertEquals("Domodossola", preservedStop.destination)
        assertEquals(listOf("Ornavasso"), preservedStop.waypoints)
        assertEquals("Ornavasso", preservedStop.poiStopLocation)

        val gemmaMidpointMissingStop = MotoAiRouteParser.parse(
            """{"destination":"Domodossola","poiCategory":"restaurant","poiStopLocation":null}"""
        ).getOrThrow()
        val filledMidpointOnly = MotoAiRouteParser.repairExplicitService(
            gemmaMidpointMissingStop,
            "andiamo a domo ossola e fermiamoci a mangiare a metà strada"
        )
        assertEquals("Domodossola", filledMidpointOnly.destination)
        assertEquals("restaurant", filledMidpointOnly.poiCategory)
        assertEquals("MIDPOINT", filledMidpointOnly.poiStopLocation)
        assertTrue(filledMidpointOnly.serviceAlongRoute)
    }

    @Test fun fallbackFromRawRequestRecoversOnlyUnambiguousLiteralRequests() {
        val direct = MotoAiRouteParser.fallbackFromRawRequest("Cercami un ristorante ad Asti")
        assertNotNull(direct)
        assertEquals("Asti", direct?.destination)
        assertEquals("restaurant", direct?.poiCategory)

        val midpoint = MotoAiRouteParser.fallbackFromRawRequest(
            "Voglio andare a Torino e fermarmi a mangiare a metà strada"
        )
        assertNotNull(midpoint)
        assertEquals("Torino", midpoint?.destination)
        assertEquals("restaurant", midpoint?.poiCategory)
        assertEquals("MIDPOINT", midpoint?.poiStopLocation)

        assertNull(MotoAiRouteParser.fallbackFromRawRequest("Portami a Firenze passando da Bologna"))
        assertNull(MotoAiRouteParser.fallbackFromRawRequest("Non voglio un ristorante ad Asti"))
    }

    @Test fun recoversExplicitMealStopWithoutLosingFinalDestination() {
        val wrong = MotoAiRouteParser.parse("""{"destination":null,"noAction":true}""").getOrThrow()
        for (request in listOf("Andiamo ad Asti e fermiamoci a mangiare a metà strada",
            "Vorrei andare ad Asti e fermarci a mangiare a metà strada")) {
            val repaired = MotoAiRouteParser.repairExplicitService(wrong, request)
            assertEquals("Asti", repaired.destination)
            assertEquals("restaurant", repaired.poiCategory)
            assertEquals("MIDPOINT", repaired.poiStopLocation)
            assertTrue(repaired.isIntermediatePoiStop)
            assertTrue(repaired.deferredService)
            assertTrue(repaired.hasRouteTarget)
            assertFalse(repaired.isRoundTrip)
        }
        assertEquals(wrong, MotoAiRouteParser.repairExplicitService(wrong,
            "Non voglio andare ad Asti e fermarci a mangiare a metà strada"))
    }

    @Test fun missingWeatherIsNotNoRisk() {
        assertEquals(ExplorerWeather.RiskLevel.UNKNOWN, ExplorerWeather.assessWindowRisk(emptyList()).riskLevel)
        assertEquals(ExplorerWeather.RiskLevel.UNKNOWN, ExplorerWeather.assessWindowRisk(listOf(null)).riskLevel)
        val clear = ExplorerWeather.Reading(15.0,0.0,0.0,5.0,10.0,0.0,0)
        assertEquals(ExplorerWeather.RiskLevel.UNKNOWN, ExplorerWeather.assessWindowRisk(listOf(clear,null)).riskLevel)
    }

    @Test fun rejectsOutputWithoutJsonObject() {
        assertTrue(MotoAiRouteParser.parse("Solo testo senza parentesi graffe").isFailure)
        assertTrue(MotoAiRouteParser.parse("{malformed json").isFailure)
    }
}
