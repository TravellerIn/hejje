package com.canis.hejje.obd

import com.canis.hejje.domain.TripRaw
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The intake temperature's trend on the trip page, from the raw readings. */
class IntakeTrendTest {
    /** Samples of 10 s each, from 1,000,000 ms on: 5 s, 15 s, 25 s, 35 s. */
    private val times = LongArray(4) { 1_005_000L + it * 10_000L }
    private fun raw(start: Long, at: LongArray, iat: FloatArray) = TripRaw(start, start + 60_000, obdT = at, obd = mapOf("iat" to iat))

    @Test fun eachMoment_isTheMeanOfItsReadings() {
        val r = raw(1_000_000, longArrayOf(1_000, 9_000, 12_000, 22_000, 31_000), floatArrayOf(30f, 32f, 35f, 38f, 40f))
        assertEquals(listOf(31f, 35f, 38f, 40f), IntakeTrend.of(listOf(r), times, 10_000).toList())
    }

    @Test fun notMeasured_staysUnknown_neverZero() {
        val r = raw(1_000_000, longArrayOf(1_000, 12_000, 22_000, 31_000), floatArrayOf(30f, Float.NaN, 38f, 40f))
        assertTrue(IntakeTrend.of(listOf(r), times, 10_000)[1].isNaN())
    }

    @Test fun piecesOfALongDrive_areOneTrend_andReadingsOutsideItAreLeftOut() {
        val a = raw(1_000_000, longArrayOf(5_000, 15_000), floatArrayOf(30f, 31f))
        val b = raw(1_020_000, longArrayOf(5_000, 15_000, 55_000), floatArrayOf(32f, 33f, 90f))
        assertEquals(listOf(30f, 31f, 32f, 33f), IntakeTrend.of(listOf(a, b), times, 10_000).toList())
    }

    @Test fun nothingToDraw_isEmpty() {
        assertEquals(0, IntakeTrend.of(emptyList(), times, 10_000).size)
        assertEquals(0, IntakeTrend.of(listOf(TripRaw(1_000_000, 1_060_000)), times, 10_000).size)
        assertEquals(0, IntakeTrend.of(listOf(raw(1_000_000, longArrayOf(5_000), floatArrayOf(30f))), times, 10_000).size)
        assertEquals(0, IntakeTrend.of(listOf(raw(1_000_000, longArrayOf(5_000), floatArrayOf(30f))), LongArray(0), 0).size)
    }
}
