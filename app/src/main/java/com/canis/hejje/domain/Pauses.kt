package com.canis.hejje.domain

import kotlin.math.max
import kotlin.math.min

/**
 * The pauses of a drive started by hand: parked with nothing to tell of it but a tap. The recording goes on
 * underneath; what lies in a pause is left out of the drive when it is saved.
 *
 * Nobody has to remember Resume: moving faster than walking for [StillWatch.MOVING_FIXES] fixes ends the pause
 * where that began. A pause tapped while rolling waits for the vehicle to come to rest; when it only drives on
 * ([ROLLING_MS]), it was no pause at all.
 */
class Pauses private constructor(val done: List<LongRange>, /** When the pause now on began; 0: none. */ val since: Long, private val stood: Boolean, private val run: Int, private val runFrom: Long) {
    constructor() : this(emptyList(), 0, false, 0, 0)

    val on: Boolean get() = since > 0
    /** Paused so far, without the pause now on. */
    val doneMs: Long get() = done.sumOf { it.last - it.first }

    fun pause(at: Long) = if (on) this else Pauses(done, at, false, 0, 0)
    fun resume(at: Long) = if (!on) this else Pauses(if (at > since) done + listOf(since..at) else done, 0, false, 0, 0)

    /** A fix with its speed, m/s (NaN says nothing). */
    fun onFix(t: Long, speed: Float, movingKmh: Float): Pauses {
        if (!on || t < since || speed.isNaN()) return this
        if (speed * 3.6f < movingKmh) return if (stood && run == 0) this else Pauses(done, since, true, 0, 0)
        val from = if (run == 0) t else runFrom
        if (run + 1 < StillWatch.MOVING_FIXES || !stood && t - since < ROLLING_MS) return Pauses(done, since, stood, run + 1, from)
        return resume(if (stood) from else since)
    }

    /** The same after all of a recording's [fixes]: a pause left open when the app was killed ends where the vehicle moved off. */
    fun after(fixes: List<RawPoint>, movingKmh: Float): Pauses = if (!on) this else fixes.fold(this) { p, f -> p.onFix(f.t, if (!f.fSpeed.isNaN()) f.fSpeed else f.speed, movingKmh) }

    /** What was driven between [start] and [end]. A pause still on lasts until the end. Never empty. */
    fun parts(start: Long, end: Long): List<LongRange> {
        val out = ArrayList<LongRange>()
        var from = start
        for (p in done + (if (on) listOf(since..max(since, end)) else emptyList())) {
            val a = max(p.first, start)
            val b = min(p.last, end)
            if (b <= a) continue
            if (a > from) out += from..a
            from = max(from, b)
        }
        if (end > from) out += from..end
        return out.ifEmpty { listOf(start..end) }
    }

    override fun toString() = done.joinToString(";") { "${it.first}-${it.last}" } + "|$since|$stood"

    companion object {
        const val ROLLING_MS = 60_000L
        /** A pause longer than this ends the drive where the pause began. */
        const val LONGEST_MS = 12 * 3_600_000L

        fun of(text: String?): Pauses = runCatching {
            val (done, since, stood) = text!!.split('|')
            Pauses(done.split(';').filter { it.isNotEmpty() }.map { r -> r.split('-').let { it[0].toLong()..it[1].toLong() } }, since.toLong(), stood.toBoolean(), 0, 0)
        }.getOrDefault(Pauses())
    }
}
