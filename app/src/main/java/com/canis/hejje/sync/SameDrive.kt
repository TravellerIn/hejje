package com.canis.hejje.sync

import com.canis.hejje.domain.Geo
import com.canis.hejje.domain.Segment
import kotlin.math.max
import kotlin.math.min

/**
 * Whether two recordings are of one drive: two phones in one car. They share at least half of the shorter one's
 * time, and were close together nearly all of it. Two cars at the same hour are two drives.
 */
object SameDrive {
    private const val LOOKS = 40
    private const val LEAST = 6
    /** GPS that is off, and clocks a few seconds apart at motorway speed. */
    private const val NEAR_M = 300.0

    fun shareTime(aStart: Long, aEnd: Long, bStart: Long, bEnd: Long): Boolean =
        min(aEnd, bEnd) - max(aStart, bStart) > 0.5 * min(aEnd - aStart, bEnd - bStart).coerceAtLeast(1)

    fun likely(a: List<Segment>, b: List<Segment>): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        val aStart = a.minOf { it.start }; val aEnd = a.maxOf { it.end }
        val bStart = b.minOf { it.start }; val bEnd = b.maxOf { it.end }
        if (!shareTime(aStart, aEnd, bStart, bEnd)) return false
        val from = max(aStart, bStart); val to = min(aEnd, bEnd)
        var looked = 0
        var near = 0
        for (i in 0 until LOOKS) {
            val t = from + (to - from) * i / (LOOKS - 1)
            val p = at(a, t) ?: continue
            val q = at(b, t) ?: continue
            looked++
            if (Geo.distance(p.first, p.second, q.first, q.second) <= NEAR_M) near++
        }
        return looked >= LEAST && near >= looked * 0.8
    }

    /** Whether [a] also holds a part that [b] knows nothing of, another drive joined to it say: then it is never left out for [b]. */
    fun holdsMore(a: List<Segment>, b: List<Segment>): Boolean {
        val from = b.minOfOrNull { it.start } ?: return true
        val to = b.maxOf { it.end }
        return a.any { it.end <= from || it.start >= to }
    }

    private fun at(s: List<Segment>, t: Long): Pair<Double, Double>? {
        val g = s.firstOrNull { t in it.start..it.end } ?: return null
        val r = g.data.route
        if (r.size == 0) return null
        val i = r.indexAt((t - g.start) / 1000f)
        return r.latAt(i) to r.lonAt(i)
    }

    /** Which of two recordings of one drive counts: the one with more of it, engine data first; the same choice everywhere. */
    fun better(a: Weight, b: Weight): Boolean = compareValuesBy(a, b, { it.obd }, { it.durationMs / 60_000 }, { it.id }) > 0

    class Weight(val id: String, val obd: Double, val durationMs: Long)
}
