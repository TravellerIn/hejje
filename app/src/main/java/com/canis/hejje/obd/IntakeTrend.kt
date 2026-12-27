package com.canis.hejje.obd

import com.canis.hejje.domain.TripRaw

/** The temperature of the air going into the engine over a drive, from its raw readings. */
object IntakeTrend {
    /**
     * The mean reading, °C, around each of [times] (in order, each standing for [spanMs]); NaN where there was
     * none. Empty when the drive has fewer than two such moments: nothing to draw.
     */
    fun of(raw: List<TripRaw>, times: LongArray, spanMs: Long): FloatArray {
        if (times.isEmpty()) return FloatArray(0)
        val sum = DoubleArray(times.size)
        val n = IntArray(times.size)
        for (r in raw) {
            val iat = r.obd["iat"] ?: continue
            for (i in 0 until minOf(iat.size, r.obdT.size)) {
                if (iat[i].isNaN()) continue
                val at = r.start + r.obdT[i]
                val after = times.binarySearch(at).let { if (it < 0) -it - 1 else it }
                val k = listOf(after - 1, after).filter { it in times.indices }.minBy { kotlin.math.abs(times[it] - at) }
                if (kotlin.math.abs(times[k] - at) > spanMs / 2) continue
                sum[k] += iat[i].toDouble()
                n[k]++
            }
        }
        if (n.count { it > 0 } < 2) return FloatArray(0)
        return FloatArray(times.size) { if (n[it] > 0) (sum[it] / n[it]).toFloat() else Float.NaN }
    }
}
