package com.canis.hejje.sync

import com.canis.hejje.domain.BackupSegment
import com.canis.hejje.domain.HejjeJson
import com.canis.hejje.domain.Saved
import com.canis.hejje.domain.Segment
import com.canis.hejje.domain.SegmentData
import com.canis.hejje.domain.TripRaw
import com.canis.hejje.domain.roads.RoadSnap
import com.canis.hejje.obd.ObdTrack
import kotlinx.serialization.builtins.ListSerializer
import java.io.DataOutputStream
import java.io.OutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest

/** Which drive a trip has: [gps] stands for what the GPS recorded, [body] for all of it with its roads, matched by version [ver]. */
data class DriveRef(val gps: String, val body: String, val ver: Int) {
    override fun toString() = "$gps $body $ver"

    companion object {
        fun of(text: String): DriveRef? = text.split(' ').takeIf { it.size >= 3 }?.let { p -> p[2].toIntOrNull()?.let { DriveRef(p[0], p[1], it) } }
        fun of(segments: List<Segment>): DriveRef {
            val gps = Content.drive(segments.map(RoadSnap::gps))
            val ver = segments.minOfOrNull { it.data.roads?.ver ?: 0 } ?: 0
            return DriveRef(gps, if (segments.all { it.data.roads == null }) gps else Content.drive(segments), ver)
        }
    }
}

/** What is kept with a trip, as the logs tell of it; what it holds is a blob, [body], when there is any. */
data class ExtraRef(val state: Int, val version: Int, val from: Long, val to: Long, val again: Long, val fetchedAt: Long, val body: String?, val source: String) {
    override fun toString() = "$state $version $from $to $again $fetchedAt ${body ?: "-"} $source"
    fun saved(kind: String, json: String?) = Saved(kind, state, source, fetchedAt, version, from, to, again, json)

    companion object {
        const val FIELD = "v"
        fun of(text: String): ExtraRef? = text.split(' ', limit = 8).takeIf { it.size == 8 }?.let { p ->
            ExtraRef(p[0].toIntOrNull() ?: return null, p[1].toIntOrNull() ?: return null, p[2].toLongOrNull() ?: return null, p[3].toLongOrNull() ?: return null, p[4].toLongOrNull() ?: return null, p[5].toLongOrNull() ?: return null, p[6].takeIf { it != "-" }, p[7])
        }
        fun of(s: Saved) = ExtraRef(s.state, s.version, s.from, s.to, s.again, s.fetchedAt, s.body?.let(Content::extra), s.source.replace('\n', ' '))
        fun id(trip: String, kind: String) = "$trip/$kind"
    }
}

/**
 * The names of drives and raw pieces: a hash of the numbers themselves, not of their text, for the same number
 * is not written alike on every Android version. `ContentTest` fails when a part is added and forgotten here.
 */
object Content {
    private val body = ListSerializer(BackupSegment.serializer())

    fun encode(segments: List<Segment>): String = HejjeJson.encodeToString(body, segments.map { BackupSegment(it.start, it.end, it.data) })
    fun decode(json: String): List<Segment> = HejjeJson.decodeFromString(body, json).map { Segment(it.start, it.end, it.data) }
    fun encode(raw: TripRaw): String = HejjeJson.encodeToString(TripRaw.serializer(), raw)
    fun decodeRaw(json: String): TripRaw = HejjeJson.decodeFromString(TripRaw.serializer(), json)

    fun drive(segments: List<Segment>): String = hash("d") { for (s in segments.sortedBy { it.start }) { writeLong(s.start); writeLong(s.end); segment(s.data) } }

    fun raw(r: TripRaw): String = hash("r") {
        writeLong(r.start); writeLong(r.end); put(r.t); put(r.lat); put(r.lon); put(r.gps); put(r.state); put(r.obdT); put(r.obd); put(r.mil)
        writeInt(r.codes.size); r.codes.forEach { text(it) }
    }

    /** Written once and passed on as it is, so its text names it. */
    fun extra(json: String): String = hash("x") { write(json.toByteArray()) }

    private fun DataOutputStream.segment(d: SegmentData) {
        route(d.route)
        val p = d.profile
        writeInt(p.stepMs); put(p.dist); put(p.moving); put(p.vmax); put(p.alt); put(p.a2); put(p.sensorMs); put(p.sacc); put(p.lat)
        writeInt(d.events.size)
        d.events.forEach { writeBoolean(it.brake); writeInt(it.tMs); writeDouble(it.lat); writeDouble(it.lon); num(it.peak) }
        writeBoolean(d.baro)
        some(d.obd) { obd(it) }
        some(d.lean) { num(it) }
        some(d.startGap) { g -> some(g.lat) { writeDouble(it) }; some(g.lon) { writeDouble(it) }; writeInt(g.from) }
        some(d.roads) { f -> writeInt(f.ver); num(f.share); some(f.gpsRoute) { route(it) }; some(f.gpsDist) { put(it) } }
    }

    private fun DataOutputStream.route(r: com.canis.hejje.domain.Route) { put(r.lat); put(r.lon); put(r.t); put(r.v); put(r.acc) }

    private fun DataOutputStream.obd(o: ObdTrack) {
        put(o.covered); put(o.rpm); put(o.rpmMax); put(o.rpmMoving); put(o.movingMs); put(o.idleMs); put(o.fuel); put(o.idleFuel); put(o.coolant); put(o.volts); put(o.speed)
        num(o.coolantStart); num(o.voltStart); text(o.fuelUnit); writeBoolean(o.hasFuel); writeBoolean(o.mil)
        writeInt(o.codes.size); o.codes.forEach { text(it) }
        writeInt(o.lane.size); write(o.lane); put(o.lugMs); writeBoolean(o.hasLoad); some(o.fuelMs) { put(it) }
    }

    private fun <T : Any> DataOutputStream.some(v: T?, write: (T) -> Unit) { writeBoolean(v != null); if (v != null) write(v) }
    private fun DataOutputStream.num(v: Float) = writeInt(v.toBits())
    private fun DataOutputStream.text(v: String?) { val b = v?.toByteArray(); writeInt(b?.size ?: -1); if (b != null) write(b) }
    private fun DataOutputStream.put(a: IntArray) { writeInt(a.size); a.forEach { writeInt(it) } }
    private fun DataOutputStream.put(a: LongArray) { writeInt(a.size); a.forEach { writeLong(it) } }
    private fun DataOutputStream.put(a: FloatArray) { writeInt(a.size); a.forEach { num(it) } }
    private fun DataOutputStream.put(a: DoubleArray) { writeInt(a.size); a.forEach { writeLong(it.toBits()) } }
    private fun DataOutputStream.put(m: Map<String, FloatArray>) { writeInt(m.size); m.toSortedMap().forEach { (k, v) -> text(k); put(v) } }

    private fun hash(kind: String, write: DataOutputStream.() -> Unit): String {
        val md = MessageDigest.getInstance("SHA-256")
        val out = DataOutputStream(DigestOutputStream(nowhere(), md).buffered(8192))
        out.write()
        out.flush()
        return kind + md.digest().take(16).joinToString("") { "%02x".format(it) }
    }

    /** `OutputStream.nullOutputStream()` came with Android 13. */
    private fun nowhere() = object : OutputStream() {
        override fun write(b: Int) {}
        override fun write(b: ByteArray, off: Int, len: Int) {}
    }
}
