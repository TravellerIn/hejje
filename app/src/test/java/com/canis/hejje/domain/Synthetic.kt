package com.canis.hejje.domain

import com.canis.hejje.data.db.ObdPointEntity
import com.canis.hejje.obd.FuelType
import com.canis.hejje.obd.ObdSample
import com.canis.hejje.obd.ObdTrack
import kotlin.random.Random

/**
 * Years of made-up driving, the same for the same seed: a fix every second and an engine reading about every second, as
 * the phone records them. With lost GPS, drives without the adapter or where it drops out, a clock that is set back,
 * very long drives, drives cut into parts and one only seconds long. Every place is made up: around 0° north, 0° east, in the sea.
 */
class Synthetic(private val seed: Int = 1, /** About how many trips a day. */ private val perDay: Double = 2.4, private val firstDay: Long = 1_640_995_200_000L) {
    class Drive(val uuid: String, val segments: List<Segment>, val raw: List<TripRaw>, val note: String, val from: String, val to: String, val tags: List<String>, val vehicle: Long, val passenger: Boolean)

    /** Trip [n] of [phone]; any one can be made without the ones before it. */
    fun drive(n: Int, phone: Int = 0): Drive {
        val r = Random(seed * 1_000_003L + phone * 7_919L + n)
        val day = (n / perDay).toLong()
        // Now and then the phone's clock was wrong by an hour.
        val start = firstDay + day * DAY + (6 + (n % perDay.toInt().coerceAtLeast(1)) * 6) * HOUR + r.nextLong(HOUR * 2) + if (r.nextInt(60) == 0) -HOUR else 0
        val minutes = when (r.nextInt(100)) { 0 -> 1; in 1..2 -> r.nextInt(240, 540); in 3..12 -> r.nextInt(60, 150); else -> r.nextInt(8, 45) }
        val home = r.nextInt(6)
        val sim = DriveSim(start, 0.05 * (home % 3) + phone * 0.4, 0.05 * (home / 3), seed = r.nextInt(), speedNoise = 0.3f, positionNoiseM = 2.5, pressureAtStart = if (phone != 1) 1005f else Float.NaN, sensors = phone == 0)
        sim.heading = r.nextDouble(360.0)
        val pieces = ArrayList<IntRange>()
        var at = 0
        while (sim.t < start + minutes * 60_000L) {
            when (r.nextInt(14)) {
                0 -> sim.idle(r.nextInt(10, 90))
                1 -> sim.drive(r.nextInt(3, 8), 0f, accel = r.nextDouble(2.0, 4.5).toFloat())
                2 -> if (r.nextInt(4) == 0) sim.tunnel(r.nextInt(20, 200))
                3 -> sim.drive(9, 8f, turnPerSec = 10.0)
                4 -> sim.drive(9, 8f, turnPerSec = -10.0)
                else -> sim.drive(r.nextInt(20, 100), r.nextInt(6, 28).toFloat(), accel = 1.6f, turnPerSec = r.nextDouble(-0.6, 0.6), climbPerSec = r.nextDouble(-0.4, 0.4).toFloat())
            }
            // Interrupted, and gone on with after a stop.
            if (r.nextInt(120) == 0 && sim.points.size - at > 60) { pieces += at until sim.points.size; at = sim.points.size; sim.t += r.nextLong(3, 25) * 60_000 }
        }
        if (sim.points.size - at > 1) pieces += at until sim.points.size
        // The adapter only, no GPS: nothing came of it.
        if (sim.points.isEmpty()) return Drive("syn-$seed-$phone-$n", emptyList(), emptyList(), "", "", "", emptyList(), 1, false)
        val engine = phone != 2 && r.nextInt(5) != 0
        val readings = if (!engine) emptyList() else {
            val dead = if (r.nextInt(12) == 0) r.nextInt(sim.points.size).let { it..it + 300 } else IntRange.EMPTY
            var warm = r.nextDouble(25.0, 60.0).toFloat()
            sim.points.mapIndexedNotNull { i, p ->
                warm = (warm + 0.12f).coerceAtMost(92f)
                if (i in dead) null else ObdPointEntity(
                    0, "", p.t + 180, p.speed * 3.6f, 850f + p.speed * 75 + r.nextInt(120), if (i % 5 == 0) warm else null, 20f + p.speed * 2, if (i % 5 == 1) 12f + p.speed else null, 2.5f + p.speed * 0.6f, null, if (i % 5 == 2) 34f else null, null,
                    if (i % 5 == 3) 60f - i / 900f else null, if (i % 5 == 4) 13.9f else null, if (i == 0) false else null, null,
                )
            }
        }
        val segments = pieces.mapNotNull { range ->
            val pts = sim.points.subList(range.first, range.last + 1)
            TripProcessor.process(pts, pts.first().t, pts.last().t, CFG)?.let { s ->
                val o = readings.filter { it.t in s.start..s.end }.map { x -> ObdSample(x.t, x.t * 1_000_000, x.speed ?: N, x.rpm ?: N, x.coolant ?: N, x.load ?: N, x.throttle ?: N, x.maf ?: N, N, x.iat ?: N, N, x.fuelLevel ?: N, x.volts ?: N) }
                val track = ObdTrack.build(o, s.start, s.data.profile.stepMs, s.data.profile.size, FuelType.PETROL, 1199, null)
                Segment(s.start, s.end, SegmentData(s.data.route, s.data.profile, s.data.events, s.data.baro, track, s.data.lean, s.data.startGap, s.data.roads))
            }
        }
        return Drive(
            "syn-$seed-$phone-$n", segments, TripRaw.pieces(sim.points, readings), if (r.nextInt(5) == 0) NOTES.random(r) else "", TOWNS[home], TOWNS[r.nextInt(TOWNS.size)],
            if (r.nextInt(3) == 0) listOf(TAGS.random(r)) else emptyList(), if (r.nextInt(6) == 0) 2 else 1, r.nextInt(25) == 0,
        )
    }

    companion object {
        private const val HOUR = 3_600_000L
        private const val DAY = 24 * HOUR
        private const val N = Float.NaN
        private val CFG = ProcessorConfig()
        val TOWNS = listOf("Lighthouse", "Old Harbour", "Pine Hill", "Market Square", "River Bend", "Sand Point", "Mill Road", "Fern Valley")
        val TAGS = listOf("Work", "Errand", "Trek", "Family")
        val NOTES = listOf("Rain all the way", "New tyres", "Took the coast road", "Slow behind lorries")
    }
}
