package com.motogps.android.ai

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
        assertTrue(intent.avoidHighways)
        assertEquals(CurvyLevel.HIGH, intent.curvyLevel)
        assertTrue(intent.isRoundTrip)
        assertEquals(120, intent.maxDurationMin)
        assertTrue(intent.waypoints.isEmpty())
        assertFalse(intent.preferHairpins)
        assertTrue(intent.asphaltOnly)
        assertTrue(intent.touristCategories.isEmpty())
        assertFalse(intent.avoidRain)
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
        assertFalse(intent.avoidRain)
    }

    @Test fun parsesAndDefensivelyNormalizesWaypoints() {
        val raw = """
            {"destination":"Torino","waypoints":[" Asti, Alba ; alba -> Bra ", null, "", "   ", "torino"],"avoidHighways":true,"curvyLevel":"MEDIUM","isRoundTrip":false,"maxDurationMin":null}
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
        assertFalse(intent.avoidRain)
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
        assertFalse(intent.avoidRain)
    }

    @Test fun parsesAvoidRainExplicitFlagAndDefaultFalse() {
        val rainRaw = """
            {"destination":null,"waypoints":[],"avoidHighways":true,"curvyLevel":"HIGH","isRoundTrip":true,"maxDurationMin":120,"avoidRain":true}
        """.trimIndent()
        val rainResult = MotoAiRouteParser.parse(rainRaw)
        assertTrue(rainResult.isSuccess)
        assertTrue(rainResult.getOrThrow().avoidRain)

        val snakeCaseRaw = """
            {"destination":null,"is_round_trip":true,"avoid_rain":"true"}
        """.trimIndent()
        val snakeResult = MotoAiRouteParser.parse(snakeCaseRaw)
        assertTrue(snakeResult.isSuccess)
        assertTrue(snakeResult.getOrThrow().avoidRain)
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
        assertFalse(intent.avoidRain)
    }

    @Test fun rejectsOutputWithoutJsonObject() {
        assertTrue(MotoAiRouteParser.parse("Solo testo senza parentesi graffe").isFailure)
        assertTrue(MotoAiRouteParser.parse("{malformed json").isFailure)
    }
}
