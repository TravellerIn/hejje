package com.canis.hejje.obd

/**
 * Decides when something about the engine is said aloud during a drive: the lamp, a hot engine, a battery that is
 * not charged. Each at most [TIMES] times in one drive, then never again in it, even if it comes back: the line on
 * the screen still says so. Knows nothing of Android; [now] below is a clock that only goes forward.
 */
class EngineVoice {
    /** The most pressing first. */
    enum class Say { HOT, LAMP, BATTERY }

    private val said = IntArray(Say.entries.size)
    private val at = LongArray(Say.entries.size)
    private var last: Long? = null
    private var hotSince: Long? = null

    /** What to say now, if anything. It counts only once [spoken] is called: a phone call may be in the way. */
    fun due(live: ObdLive, now: Long): Say? {
        val s = live.sample
        if (live.status != ObdStatus.LIVE || s == null) { hotSince = null; return null }
        hotSince = when {
            s.coolant.isNaN() -> null
            s.coolant >= EngineLimits.HOT_C -> hotSince ?: now
            else -> null
        }
        // One after the other, never over each other.
        if (last?.let { now - it < BETWEEN_MS } == true) return null
        return Say.entries.firstOrNull { wrong(it, live, s, now) && its(it, now) }
    }

    private fun wrong(what: Say, live: ObdLive, s: ObdSample, now: Long) = when (what) {
        Say.HOT -> hotSince?.let { now - it >= HOT_FOR_MS } == true
        Say.LAMP -> live.mil
        Say.BATTERY -> !s.volts.isNaN() && live.lowSince?.let { s.t - it >= EngineLimits.LOW_FOR_MS } == true
    }

    private fun its(what: Say, now: Long): Boolean {
        val n = said[what.ordinal]
        return n == 0 || n < TIMES && now - at[what.ordinal] >= PAUSES_MS[n - 1]
    }

    fun spoken(what: Say, now: Long) {
        said[what.ordinal]++
        at[what.ordinal] = now
        last = now
    }

    companion object {
        const val TIMES = 3
        /** Again 2 minutes after the first time, and 5 minutes after it. */
        private val PAUSES_MS = longArrayOf(2 * 60_000L, 3 * 60_000L)
        const val HOT_FOR_MS = 15_000L
        const val BETWEEN_MS = 20_000L
    }
}
