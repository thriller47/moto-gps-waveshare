package com.motogps.android.ai

import com.motogps.android.viewmodel.PlaceSearchResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpokenStreetAddressRc3Test {
    @Test fun civicBoundaryRetainsCompoundMunicipalityWithAndWithoutPreposition() {
        for(query in listOf("via roma 12 borgo a mozzano","via roma 12 a borgo a mozzano",
            "via roma 12 ad borgo a mozzano")) {
            val parsed=SpokenStreetAddress.parse(query)!!
            assertEquals("via roma 12, borgo a mozzano",parsed.qualifiedQuery)
            val actual=PlaceSearchResult("12","Via Roma 12, Borgo a Mozzano",
                "Borgo a Mozzano, Toscana",44.0,10.0,photonKind="Indirizzo")
            assertTrue(parsed.matches(actual))
            assertFalse(parsed.matches(actual.copy(address="Via Roma 12, Mozzano",displayArea="Mozzano")))
            assertFalse(parsed.matches(actual.copy(address="Via Roma 13, Borgo a Mozzano")))
        }
    }

    @Test fun keepsInternalRoadPrepositionAndConservativeSuffixBehavior() {
        assertEquals("via ponte a elsa 12, empoli",
            SpokenStreetAddress.parse("via ponte a elsa 12 a empoli")?.qualifiedQuery)
        assertNull(SpokenStreetAddress.parse("via roma 12 bis borgo a mozzano"))
        assertEquals("via roma 12 bis, borgo a mozzano",
            SpokenStreetAddress.parse("via roma 12 bis a borgo a mozzano")?.qualifiedQuery)
        assertNull(SpokenStreetAddress.parse("via roma 12 a"))
        assertNull(SpokenStreetAddress.parse("via 4 novembre mondovì"))
        assertEquals("via ponte, elsa",SpokenStreetAddress.parse("via ponte a elsa")?.qualifiedQuery)
    }
}
