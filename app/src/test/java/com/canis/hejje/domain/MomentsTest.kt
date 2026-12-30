package com.canis.hejje.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MomentsTest {
    @Test fun aKind_isOneOfOurs_orThePersonsWordOnOneLine() {
        assertEquals(Moments.COFFEE, Moments.kindOf(" Coffee "))
        assertEquals("Bird watching", Moments.kindOf("  Bird \n watching "))
        assertEquals("", Moments.kindOf("   "))
        assertEquals(Moments.MAX_KIND, Moments.kindOf("x".repeat(500)).length)
    }

    @Test fun ownKinds_areOfferedOnce_asLastWritten() {
        assertEquals(listOf("Temple", "ಚಹಾ"), Moments.own(listOf("Temple", "", "food", "temple", "FUEL", "ಚಹಾ", " Temple ")))
    }

    @Test fun placeAndTrip_comeFromTheTime() {
        val a = DriveSim().drive(60, 10f).segment()
        val m = { t: Long -> Moment(1, "u$t", "", "", "", null, null, t) }
        assertEquals(listOf(a.start, a.end), Moments.during(listOf(m(a.end), m(a.end + 1), m(a.start), m(a.start - 1)), a.start, a.end).map { it.time })
        val (lat, lon) = Moments.placeAt(listOf(a), a.end)!!
        assertEquals(a.data.route.lat.last(), lat, 1e-6); assertEquals(a.data.route.lon.last(), lon, 1e-6)
        assertNull("not recorded then", Moments.placeAt(listOf(a), a.end + 60_000))
    }

    @Test fun search_findsEveryWord_inAnyOrder_alsoInKannada() {
        val t = listOf("Tea or coffee", "Anand's", "Good filter coffee", "Sun 27 December", "ಚಹಾ ಅಂಗಡಿ")
        for (q in listOf("", "tea", "ANAND", "dec coff", "27 filter", "ಅಂಗ")) assertTrue(q, Moments.matches(q, t))
        for (q in listOf("lunch", "tea lunch", "nand")) assertFalse(q, Moments.matches(q, t))
    }
}
