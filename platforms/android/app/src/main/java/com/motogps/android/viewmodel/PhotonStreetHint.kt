package com.motogps.android.viewmodel

/** Restrict hints to actual Photon street/house records, not POIs or settlements. */
internal object PhotonStreetHint {
    fun clean(value: String?): String? = value?.trim()?.takeIf {
        it.isNotEmpty() && it.length <= 200 && !it.equals("null", true) &&
            it.none { c -> c.isISOControl() }
    }

    fun online(type: String, key: String, name: String, street: String, house: String): String? =
        when {
            type == "street" && key in setOf("", "highway") -> clean(street) ?: clean(name)
            type == "house" && key in setOf("", "building", "addr", "place") &&
                clean(house) != null -> clean(street)
            else -> null
        }

    fun offline(kind: String, name: String, street: String, house: String): String? =
        when (kind.lowercase(java.util.Locale.ROOT)) {
            "street" -> clean(street) ?: clean(name)
            "house" -> if (clean(house) != null) clean(street) else null
            else -> null
        }
}
