package com.canis.hejje.ui.detail

import com.canis.hejje.domain.Extras
import org.junit.Assert.assertEquals
import org.junit.Test

class LandGapsTest {
    private fun parts(whole: Double, vararg l: Extras.Crossed) = withGaps(l.toList(), whole).map { Triple(it.name, it.fromM.toInt(), it.toM.toInt()) }

    @Test
    fun whatHasNoNameIsSaidAndCountsInTheShares() = assertEquals(
        listOf(Triple("Deccan Plateau", 0, 18_000), Triple("", 18_000, 40_000), Triple("Western Ghats", 40_000, 100_000), Triple("", 100_000, 120_000)),
        parts(120_000.0, Extras.Crossed("Deccan Plateau", 0.0, 18_000.0), Extras.Crossed("Western Ghats", 40_000.0, 100_000.0)),
    )

    @Test
    fun aGapUnderAKilometreIsNotShown() = assertEquals(
        listOf(Triple("A", 500, 60_000), Triple("B", 60_900, 119_500)),
        parts(120_000.0, Extras.Crossed("A", 500.0, 60_000.0), Extras.Crossed("B", 60_900.0, 119_500.0)),
    )
}
