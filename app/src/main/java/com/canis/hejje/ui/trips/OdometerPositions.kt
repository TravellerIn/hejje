package com.canis.hejje.ui.trips

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.round

/**
 * Drum positions for [value], index 0 = tenths, 1 = ones, 2 = tens and so on. Like a mechanical
 * odometer, a drum only turns while the drum below it goes from 9 to 0.
 */
internal fun odometerPositions(value: Float, wholeDrums: Int): FloatArray {
    val out = FloatArray(wholeDrums + 1)
    // 376.4 is stored as 376.39999…: treat a hair's breadth from a digit as that digit, so drums rest square.
    out[0] = ((value * 10f) % 10f).let { val r = round(it); if (abs(it - r) < 0.003f) r % 10f else it }
    for (i in 1..wholeDrums) {
        val base = floor(value / 10f.pow(i - 1)) % 10f
        val below = out[i - 1]
        out[i] = base + if (below > 9f) below - 9f else 0f
    }
    return out
}
