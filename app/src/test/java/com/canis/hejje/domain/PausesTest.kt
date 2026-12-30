package com.canis.hejje.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PausesTest {
    private fun Pauses.feed(from: Int, vararg kmh: Int) = kmh.foldIndexed(this) { i, p, v -> p.onFix((from + i) * 1000L, v / 3.6f, 10f) }

    @Test fun whatWasPausedIsCutOut() {
        val p = Pauses().pause(100).resume(300).pause(500).resume(600)
        assertEquals(listOf(0L..100L, 300L..500L, 600L..900L), p.parts(0, 900))
        assertEquals(300L, p.doneMs)
        assertEquals("still on at the end", listOf(0L..700L), Pauses().pause(700).parts(0, 900))
        assertEquals("paused from the first moment", listOf(50L..90L), Pauses().pause(10).resume(50).parts(10, 90))
        assertEquals("never nothing at all", listOf(10L..90L), Pauses().pause(10).parts(10, 90))
        assertEquals("the end was moved to before a pause", listOf(0L..80L), p.parts(0, 80))
    }

    @Test fun forgottenResume_endsWhereTheVehicleMovedOff() {
        val p = Pauses().pause(1_000).feed(2, 0, 0, 4, 0, 20, 30, 40, 50)
        assertFalse(p.on)
        assertEquals(listOf(1_000L..6_000L), p.done)
        assertTrue("walking about is no driving", Pauses().pause(1_000).feed(2, *IntArray(600) { 6 }).on)
        assertTrue("nor is one jump of the GPS", Pauses().pause(1_000).feed(2, 0, 40, 50, 0, 0).on)
    }

    @Test fun pausedWhileRolling_waitsForTheStop_andDrivingOnIsNoPause() {
        assertTrue(Pauses().pause(1_000).feed(2, *IntArray(20) { 40 }, 0, 0, 0).on)
        val on = Pauses().pause(1_000).feed(2, *IntArray(70) { 40 })
        assertFalse(on.on)
        assertEquals("nothing is left out", 0, on.done.size)
    }

    @Test fun keptAsText_andBadTextIsNone() {
        val p = Pauses().pause(100).resume(300).pause(500)
        assertEquals(p.toString(), Pauses.of(p.toString()).toString())
        assertEquals(500L, Pauses.of(p.toString()).since)
        for (bad in listOf(null, "", "x|y|z", "1-|0|false")) assertEquals(0, Pauses.of(bad).done.size)
    }
}
