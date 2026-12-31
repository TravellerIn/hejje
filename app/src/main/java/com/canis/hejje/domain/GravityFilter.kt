package com.canis.hejje.domain

import kotlin.math.sqrt

/**
 * Tells gravity from motion for a phone whose Android does not: from the plain accelerometer, of which gravity
 * is the part that stays. It follows slowly, so that braking is hardly taken for it, and starts anew
 * when the phone lies differently for more than a moment.
 */
class GravityFilter {
    val gravity = FloatArray(3)
    val linear = FloatArray(3)
    private val recent = FloatArray(3)
    private var last = 0L
    private var turnedSince = 0L

    fun reset() { last = 0L; turnedSince = 0L }

    /** One reading [a] of the accelerometer at [t], ns; [gravity] and [linear] are its two parts. */
    fun add(t: Long, a: FloatArray) {
        if (last == 0L) { for (i in 0..2) { gravity[i] = a[i]; recent[i] = a[i] } }
        val dt = if (last == 0L) 0f else ((t - last) / 1e9f).coerceIn(0f, 0.2f)
        last = t
        for (i in 0..2) {
            gravity[i] += (a[i] - gravity[i]) * dt / (FOLLOW_S + dt)
            recent[i] += (a[i] - recent[i]) * dt / (RECENT_S + dt)
        }
        // Further from where down was than any braking or turn tips it.
        val cos = (0..2).sumOf { (gravity[it] * recent[it]).toDouble() } / (norm(gravity) * norm(recent)).coerceAtLeast(1e-6)
        if (cos >= TURNED_COS) turnedSince = 0L
        else if (turnedSince == 0L) turnedSince = t
        else if (t - turnedSince >= TURNED_NS) { recent.copyInto(gravity); turnedSince = 0L }
        for (i in 0..2) linear[i] = a[i] - gravity[i]
    }

    private fun norm(v: FloatArray) = sqrt((v[0] * v[0] + v[1] * v[1] + v[2] * v[2]).toDouble())

    private companion object {
        const val FOLLOW_S = 12f
        const val RECENT_S = 0.3f
        /** 30 degrees: 5.7 m/s² sideways. */
        const val TURNED_COS = 0.866
        const val TURNED_NS = 700_000_000L
    }
}
