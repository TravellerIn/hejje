package com.canis.hejje.recording

import android.os.SystemClock

/**
 * The time a drive is recorded by: the phone's clock as the drive began, and from there on the time that
 * passes ([steady], which nobody can set). A clock put right on the way changes neither the order of what is
 * recorded nor how long it took. Between drives it is the phone's clock.
 */
class DriveClock(private val wall: () -> Long = System::currentTimeMillis, private val steady: () -> Long = SystemClock::elapsedRealtime) {
    @Volatile private var anchor: Long? = null

    fun now(): Long = anchor?.let { it + steady() } ?: wall()

    /** A drive begins at [at]. */
    fun begin(at: Long) { anchor = at - steady() }

    /** A drive goes on in a new process: by the phone's clock, but never before the [last] that was recorded. */
    fun resume(last: Long) = begin(maxOf(wall(), last + 1))

    fun end() { anchor = null }

    companion object {
        /** The one the app records by. */
        val app = DriveClock()
    }
}
