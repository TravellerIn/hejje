package com.canis.hejje.ui.detail

import com.canis.hejje.domain.Segment
import kotlin.math.max

/** Speed-over-time series for the chart, with the place and time of every sample. */
class ChartSeries(
    val speeds: FloatArray, val times: LongArray, val lat: DoubleArray, val lon: DoubleArray, val alts: FloatArray = FloatArray(speeds.size) { Float.NaN },
    /** How much time one sample stands for, ms. */
    val spanMs: Long = 0,
) {
    val size: Int get() = speeds.size

    companion object {
        val EMPTY = ChartSeries(FloatArray(0), LongArray(0), DoubleArray(0), DoubleArray(0), FloatArray(0))
        private const val MAX_SAMPLES = 240

        fun of(segments: List<Segment>): ChartSeries {
            val total = segments.sumOf { it.data.profile.size }
            if (total == 0) return EMPTY
            val group = max(1, (total + MAX_SAMPLES - 1) / MAX_SAMPLES)
            val speeds = ArrayList<Float>()
            val times = ArrayList<Long>()
            val lat = ArrayList<Double>()
            val lon = ArrayList<Double>()
            val alts = ArrayList<Float>()
            for (s in segments) {
                val p = s.data.profile
                val r = s.data.route
                var i = 0
                while (i < p.size) {
                    val end = minOf(p.size, i + group)
                    var dist = 0f
                    var altSum = 0f
                    var altN = 0
                    for (k in i until end) {
                        dist += p.dist[k]
                        if (k < p.alt.size && !p.alt[k].isNaN()) { altSum += p.alt[k]; altN++ }
                    }
                    alts += if (altN > 0) altSum / altN else Float.NaN
                    val mid = (i + end) / 2f * p.stepMs
                    speeds += dist / ((end - i) * p.stepMs / 1000f)
                    times += s.start + mid.toLong()
                    val idx = r.indexAt(mid / 1000f)
                    lat += r.latAt(idx)
                    lon += r.lonAt(idx)
                    i = end
                }
            }
            return ChartSeries(speeds.toFloatArray(), times.toLongArray(), lat.toDoubleArray(), lon.toDoubleArray(), alts.toFloatArray(), group * segments.maxOf { it.data.profile.stepMs }.toLong())
        }
    }
}
