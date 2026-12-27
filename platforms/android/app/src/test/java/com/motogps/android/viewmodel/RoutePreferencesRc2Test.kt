package com.motogps.android.viewmodel

import com.motogps.android.routing.*
import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class RoutePreferencesRc2Test {
    private val point = PlaceSearchResult("A", "", "", 45.0, 7.0)

    @Test fun allStylesAndFlagsSurviveCheckpointAndSavedTour() {
        for (style in RouteStyle.entries) for (mask in 0..31) {
            val p = RoutePreferences(style, mask and 1 != 0, mask and 2 != 0,
                mask and 4 != 0, mask % 4, mask and 8 != 0, mask and 16 != 0)
            val session = TourSession(point, listOf(point), 0, p, 45.0, 7.0, 1, true)
            val tour = SavedCircularTour("t", "Tour", 45.0 to 7.0, 100, 0,
                listOf(point), listOf(point), p)
            for (restored in listOf(
                TourSessionStore.decode(TourSessionStore.encode(session)).preferences,
                SavedCircularTourStore.decode(SavedCircularTourStore.encode(listOf(tour))).single().preferences,
                RoutePreferencesCodec.decode(RoutePreferencesCodec.encode(p)))) {
                assertEquals(p, restored)
                assertEquals(p.applyTo(JSONObject()).toString(), restored.applyTo(JSONObject()).toString())
            }
        }
    }

    @Test fun globalSharedPreferencesRoundTripAndLegacyRead() {
        val values = mutableMapOf<String, Any?>("style" to "SECONDARY", "avoid_tolls" to true)
        val editor = Proxy.newProxyInstance(SharedPreferences.Editor::class.java.classLoader,
            arrayOf(SharedPreferences.Editor::class.java)) { proxy, method, args ->
            when (method.name) {
                "putString", "putBoolean", "putInt" -> { values[args[0] as String] = args[1]; proxy }
                "apply" -> null
                else -> error("Unexpected editor method: ${method.name}")
            }
        } as SharedPreferences.Editor
        val prefs = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java)) { _, method, args ->
            when (method.name) {
                "getString", "getBoolean", "getInt" -> values[args[0] as String] ?: args[1]
                "edit" -> editor
                else -> error("Unexpected preferences method: ${method.name}")
            }
        } as SharedPreferences
        assertEquals(RoutePreferences(RouteStyle.SECONDARY, avoidTolls = true),
            RoutePreferencesCodec.readShared(prefs))
        val selected = RoutePreferences(RouteStyle.TOURING, avoidHighways = true,
            avoidFerries = true, curveLevel = 3, preferHighways = true, excludeUnpaved = true)
        RoutePreferencesCodec.writeShared(prefs, selected)
        assertEquals(selected, RoutePreferencesCodec.readShared(prefs))
        assertEquals(true, values["prefer_highways"])
        assertEquals(true, values["exclude_unpaved"])
    }

    @Test fun legacyDefaultsAndExplicitFalse() {
        val old = JSONObject().put("style", "TOURING").put("highways", true).put("curves", 2)
        assertEquals(RoutePreferences(RouteStyle.TOURING, avoidHighways = true, curveLevel = 2),
            RoutePreferencesCodec.decode(old))
        assertEquals(RouteStyle.PANORAMIC, RoutePreferencesCodec.decode(JSONObject(), RouteStyle.PANORAMIC).style)
    }

    @Test fun retainedViewModelDoesNotReloadDefaultsDuringOverride() {
        val gate = RoutePreferencesLoadGate()
        val defaults = RoutePreferences(preferHighways = true)
        var current = RoutePreferences()
        gate.loadOnce { current = defaults }
        assertEquals(defaults, current)
        val trip = RoutePreferences(RouteStyle.TOURING, excludeUnpaved = true)
        current = trip
        gate.loadOnce { current = defaults }
        assertEquals(trip, current)
        val fresh = RoutePreferencesLoadGate()
        fresh.loadOnce { current = defaults }
        assertEquals(defaults, current)
    }

    @Test fun syntheticProvenanceSurvivesPersistenceButMandatoryIsNeverSynthetic() {
        val hint = point.copy(name = "Tappa automatica 1", displayArea = "Tour automatico",
            automaticRouteHint = true)
        val session = TourSession(point, listOf(hint), 0, RoutePreferences(), 45.0, 7.0, 1, true)
        assertTrue(TourSessionStore.decode(TourSessionStore.encode(session)).stops.single().automaticRouteHint)
        val legacy = JSONObject(TourSessionStore.encode(session))
        legacy.getJSONArray("stops").getJSONObject(0).remove("automaticRouteHint")
        assertTrue(TourSessionStore.decode(legacy.toString()).stops.single().automaticRouteHint)
        val mandatory = SavedCircularTour("t", "Tour", 45.0 to 7.0, 100, 0,
            listOf(hint), listOf(hint), RoutePreferences())
        val restored = SavedCircularTourStore.decode(SavedCircularTourStore.encode(listOf(mandatory))).single()
        assertFalse(restored.mandatory.single().automaticRouteHint)
        assertFalse(restored.via.single().automaticRouteHint)
        assertFalse(AutomaticRouteHints.legacySynthetic("Tappa automatica 1", "DNA stradale", ""))
    }
}
