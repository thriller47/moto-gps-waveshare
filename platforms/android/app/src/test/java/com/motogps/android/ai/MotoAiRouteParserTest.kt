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
    }

    @Test fun rejectsOutputWithoutJsonObject() {
        assertTrue(MotoAiRouteParser.parse("Solo testo senza parentesi graffe").isFailure)
        assertTrue(MotoAiRouteParser.parse("{malformed json").isFailure)
    }
}
