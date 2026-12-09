package com.motogps.android.ai

import com.motogps.android.viewmodel.PhotonOfflineRanking
import com.motogps.android.viewmodel.PlaceSearchResult

/**
 * A spoken street qualified by a municipality ("Corso Francia a Cuneo").
 * Tried before the unqualified query; exact validation is required. Preserve the full
 * street (including its internal prepositions and house number); never use a
 * fuzzy street or town match for this fallback.
 */
internal data class SpokenStreetAddress(val street: String, val municipality: String) {
    val qualifiedQuery: String get() = "$street, $municipality"

    fun matches(place: PlaceSearchResult): Boolean {
        if (place.photonKind in setOf("Area amministrativa", "Centro abitato", "Località")) return false
        val parts = place.address.split(',').map { PhotonOfflineRanking.normalize(it) }
            .filter { it.isNotBlank() }
        val city = PhotonOfflineRanking.normalize(municipality)
        val road = PhotonOfflineRanking.normalize(street)
        // Offline Photon uses separate postcode/city fields; online Photon
        // joins them in the last address component. Never infer the city from
        // the street name, region, or an arbitrary word in the display label.
        fun withoutPostcode(value: String) = value.replace(Regex("^\\d{5} "), "")
        val addressCity = parts.lastOrNull()?.let(::withoutPostcode)
        val areaCity = withoutPostcode(PhotonOfflineRanking.normalize(place.displayArea.substringBefore(',')))
        if (addressCity != city || areaCity != city) return false
        val first = parts.firstOrNull() ?: return false
        if (first == road) return true
        // Some street records have no separate street field. Accept an exact
        // name only if the address contains locality/postcode alone and
        // no requested house number would be lost.
        return !PhotonOfflineRanking.containsHouseNumber(road) &&
            PhotonOfflineRanking.normalize(place.name) == road &&
            parts.all { withoutPostcode(it) == city || it.matches(Regex("\\d{5}")) }
    }

    companion object {
        private val separator = Regex("\\s+(?:a|ad)\\s+", RegexOption.IGNORE_CASE)
        private val locality = Regex("[\\p{L}\\p{M}][\\p{L}\\p{M}\\s'’\\-]*")

        fun parse(query: String): SpokenStreetAddress? {
            if (query.contains(',') || !PhotonOfflineRanking.startsWithRoadPrefix(query)) return null
            val split = separator.findAll(query).lastOrNull() ?: return null
            val street = query.substring(0, split.range.first).trim().replace(Regex("\\s+"), " ")
            val town = query.substring(split.range.last + 1).trim().replace(Regex("\\s+"), " ")
            if (PhotonOfflineRanking.words(street).size < 2 || !locality.matches(town)) return null
            return SpokenStreetAddress(street, town)
        }
    }
}
