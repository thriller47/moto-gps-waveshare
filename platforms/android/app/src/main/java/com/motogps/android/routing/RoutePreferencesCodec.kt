package com.motogps.android.routing

import android.content.SharedPreferences
import org.json.JSONObject

/** All persisted preference fields; v1 files without the two new flags still read. */
internal object RoutePreferencesCodec {
    private val sharedKeys = mapOf(
        "style" to "style", "highways" to "avoid_highways", "tolls" to "avoid_tolls",
        "ferries" to "avoid_ferries", "curves" to "curve_level",
        "preferHighways" to "prefer_highways", "excludeUnpaved" to "exclude_unpaved"
    )

    fun encode(p: RoutePreferences): JSONObject = JSONObject()
        .put("style", p.style.name).put("highways", p.avoidHighways)
        .put("tolls", p.avoidTolls).put("ferries", p.avoidFerries)
        .put("curves", p.curveLevel).put("preferHighways", p.preferHighways)
        .put("excludeUnpaved", p.excludeUnpaved)

    fun decode(j: JSONObject, fallbackStyle: RouteStyle = RouteStyle.FASTEST): RoutePreferences =
        RoutePreferences(
            style = RouteStyle.entries.firstOrNull { it.name == j.optString("style") } ?: fallbackStyle,
            avoidHighways = j.optBoolean("highways"),
            avoidTolls = j.optBoolean("tolls"),
            avoidFerries = j.optBoolean("ferries"),
            curveLevel = j.optInt("curves").coerceIn(0, 3),
            preferHighways = j.optBoolean("preferHighways"),
            excludeUnpaved = j.optBoolean("excludeUnpaved"))

    fun readShared(saved: SharedPreferences): RoutePreferences {
        val json = JSONObject()
        for ((key, sharedKey) in sharedKeys) when (key) {
            "style" -> json.put(key, saved.getString(sharedKey, RouteStyle.FASTEST.name))
            "curves" -> json.put(key, saved.getInt(sharedKey, 0))
            else -> json.put(key, saved.getBoolean(sharedKey, false))
        }
        return decode(json)
    }

    fun writeShared(saved: SharedPreferences, p: RoutePreferences) {
        val json = encode(p)
        val edit = saved.edit()
        for ((key, sharedKey) in sharedKeys) when (key) {
            "style" -> edit.putString(sharedKey, json.getString(key))
            "curves" -> edit.putInt(sharedKey, json.getInt(key))
            else -> edit.putBoolean(sharedKey, json.getBoolean(key))
        }
        edit.apply()
    }
}

/** Activity recreation must not reload defaults into the retained ViewModel. */
internal class RoutePreferencesLoadGate {
    private var initialized = false
    fun loadOnce(load: () -> Unit) {
        if (initialized) return
        load()
        initialized = true
    }
    fun markInitialized() { initialized = true }
}
