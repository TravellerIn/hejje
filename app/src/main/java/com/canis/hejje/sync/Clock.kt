package com.canis.hejje.sync

/**
 * A hybrid logical clock as text that sorts: milliseconds, a counter, then the device that made the edit.
 * It is never behind anything this device has seen, so an edit made after seeing another one always wins
 * over it, however wrong the phone's own time is.
 */
object Clock {
    private const val MS = 12
    private const val N = 4
    private const val HEAD = MS + N

    fun text(ms: Long, n: Int, device: String): String =
        ms.coerceIn(0, 0xffffffffffffL).toString(16).padStart(MS, '0') + n.toString(16).padStart(N, '0') + device

    fun ms(clock: String): Long = clock.take(MS).toLong(16)
    fun device(clock: String): String = clock.drop(HEAD)
    private fun n(clock: String): Int = clock.substring(MS, HEAD).toInt(16)

    /** Of an edit from before this format, when only the time was kept: the same wherever it is read. */
    fun old(ms: Long): String = text(ms, 0, "")

    /** The first one after [last] and not before [now]. */
    fun next(last: String?, now: Long, device: String): String {
        if (last == null) return text(now, 0, device)
        val was = ms(last)
        return if (now > was) text(now, 0, device) else if (n(last) < 0xffff) text(was, n(last) + 1, device) else text(was + 1, 0, device)
    }

    /** Whether (value, clock) wins over (value, clock): the later one, and for the same clock the larger value. Never both, never neither. */
    fun wins(value: String, clock: String, over: String, overClock: String): Boolean = compareValuesBy(clock to value, overClock to over, { it.first }, { it.second }) > 0
}
