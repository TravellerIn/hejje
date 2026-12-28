package com.canis.hejje.recording

/** Which of a position's values a recording may use. One for each recording. */
internal class Fixes {
    /** Heights above the sea, or above the ellipsoid GPS counts from: up to 100 m apart. The first height decides. */
    private var sea: Boolean? = null

    /** The height to store: always of the same kind within a recording, else NaN. */
    fun height(aboveSea: Float?, aboveEllipsoid: Float?): Float {
        if (sea == null) sea = if (aboveSea != null) true else if (aboveEllipsoid != null) false else null
        return (if (sea == true) aboveSea else aboveEllipsoid) ?: Float.NaN
    }

    companion object {
        private const val OLD_MS = 10_000L

        /**
         * A position measured well before the recording began ([runningMs] ago) is where the phone was, not where it is. One
         * measured since then is kept however late it comes: a phone that was held up hands over what it had.
         */
        fun fresh(ageMs: Long, runningMs: Long) = ageMs <= maxOf(OLD_MS, runningMs)
    }
}
