package com.canis.hejje.ui

import com.canis.hejje.domain.Zone
import com.canis.hejje.ui.search.searchBox
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What is sent of the drives when a place is searched on the map. */
class SearchBoxTest {
    @Test fun theArea_givesNoEndOfADriveAway() {
        // Whole degrees: west, north, east, south.
        assertArrayEquals(doubleArrayOf(77.0, 14.0, 78.0, 12.0), searchBox(listOf(12.9716 to 77.5946, 13.1234 to 77.6), emptyList())!!, 0.0)
        assertArrayEquals("moved by a few streets, the same is sent", searchBox(listOf(12.9716 to 77.5946), emptyList()), searchBox(listOf(12.9790 to 77.5901), emptyList()), 0.0)
    }

    @Test fun aPrivatePlace_isLeftOut() {
        val home = Zone(15.5, 80.2, 300.0)
        assertArrayEquals(searchBox(listOf(12.9 to 77.5), emptyList()), searchBox(listOf(12.9 to 77.5, 15.5001 to 80.2001), listOf(home)), 0.0)
        assertNull("only drives at home: nothing is told of where", searchBox(listOf(15.5 to 80.2), listOf(home)))
    }
}
