package com.canis.hejje.domain

import com.canis.hejje.replay.Weather
import com.canis.hejje.ui.ObdFormat
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Figures say what they are, and nothing is made up for what is missing. */
class HonestFiguresTest {
    private val was = Locale.getDefault()
    @Before fun english() = Locale.setDefault(Locale.UK)
    @After fun back() = Locale.setDefault(was)

    @Test fun speedBandsInMiles_areNamedByTheirRealLimits() {
        val f = Formatter(miles = true)
        // 30, 60, 90 and 120 km/h.
        assertEquals(listOf("0–19", "19–37", "37–56", "56–75", "75+"), (0..4).map { f.band(it) })
        assertEquals(listOf("0–30", "30–60"), (0..1).map { Formatter(miles = false).band(it) })
    }

    @Test fun milesPerGallon_saysWhichGallon() = assertTrue(ObdFormat.economy(15.8f, "L", true), ObdFormat.economy(15.8f, "L", true).endsWith("37.2 mpg (US)"))

    @Test fun anHourWithoutItsRainOrKind_isNotDryAndClear() {
        fun body(rain: String, code: String) = """{"hourly":{"time":["2026-01-01T00:00"],"cloud_cover":[40],"precipitation":[$rain],"weather_code":[$code]}}"""
        val at = listOf(1_767_225_600L to 0)
        assertNull(Weather.parse(body("null", "61"), at)); assertNull(Weather.parse(body("2.0", "null"), at))
        assertEquals(2.0, Weather.parse(body("2.0", "61"), at)!!.single().rain, 0.0)
    }
}
