package com.canis.hejje.desktop

import com.canis.hejje.domain.BackupZone
import com.canis.hejje.domain.Garage
import com.canis.hejje.domain.Geo
import com.canis.hejje.domain.Segment
import com.canis.hejje.domain.Simplifier
import com.canis.hejje.domain.StatsCalculator
import com.canis.hejje.domain.TripRaw
import com.canis.hejje.domain.TripSearch
import com.canis.hejje.domain.Vehicle
import com.canis.hejje.obd.ObdStats
import com.canis.hejje.sync.Content
import com.canis.hejje.sync.DriveRef
import com.canis.hejje.sync.Engine
import com.canis.hejje.sync.Field
import com.canis.hejje.sync.Replica
import com.canis.hejje.sync.Row
import com.canis.hejje.sync.SameDrive
import com.canis.hejje.sync.Store
import com.canis.hejje.sync.Taken
import com.canis.hejje.sync.Things
import com.canis.hejje.sync.TripFields
import com.canis.hejje.sync.count
import com.canis.hejje.sync.list
import com.canis.hejje.sync.one
import java.io.File
import java.nio.ByteBuffer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** A trip in the list: worked out once, when its drive came in or was edited. */
class TripRow(
    val id: String, val start: Long, val end: Long, val distanceM: Double, val movingMs: Long, val maxSpeed: Double, val from: String?, val to: String?, val note: String,
    val tags: List<String>, val vehicle: Long?, val passenger: Boolean, val source: String, val fuel: Double?, val hard: Int, /** The same drive from another device, which counts instead. */ val twin: String?,
    val line: DoubleArray, val startLat: Double, val startLon: Double, val endLat: Double, val endLon: Double,
)

data class Filter(val text: String = "", val device: String? = null, val from: LocalDate? = null, val to: LocalDate? = null, val tag: String? = null, val place: String? = null)

class Place(val id: String, val zone: BackupZone)
class DeviceRow(val id: String, val name: String, val app: String, val trips: Int, val lastTrip: Long, val here: Boolean, val files: Int)
class Total(val key: String, val trips: Int, val distanceM: Double, val movingMs: Long, val fuel: Double, val fuelM: Double, val hard: Int)

/** A trip opened: all of it, as it was recorded. */
class TripPage(val row: TripRow, val segments: List<Segment>, val vehicle: Vehicle, val obd: ObdStats?, val twin: TripRow?, val fields: Map<String, Field>)

/**
 * The desktop's own copy of all trips. The records of [Store] are the truth here, drives and raw recordings included;
 * the table for the list is made from them and can be made again.
 */
class Library(val file: File, now: () -> Long = System::currentTimeMillis) : Replica, AutoCloseable {
    private val db = Jdbc(file)
    val store = Store(db, now)
    private val zone: ZoneId get() = ZoneId.systemDefault()

    init {
        db.tx {
            db.run(
                "CREATE TABLE IF NOT EXISTS list(id TEXT PRIMARY KEY, start INTEGER, stop INTEGER, distance REAL, moving INTEGER, top REAL, place_a TEXT, place_b TEXT, note TEXT, tags TEXT, vehicle INTEGER, " +
                    "passenger INTEGER, source TEXT, fuel REAL, hard INTEGER, twin TEXT, line BLOB, lat_a REAL, lon_a REAL, lat_b REAL, lon_b REAL, words TEXT, month TEXT) WITHOUT ROWID",
            )
            db.run("CREATE INDEX IF NOT EXISTS list_start ON list(start DESC)")
            // Totals never read the wide rows.
            db.run("CREATE INDEX IF NOT EXISTS list_month ON list(month, twin, distance, moving, fuel, hard, vehicle, source)")
            db.run("CREATE INDEX IF NOT EXISTS list_source ON list(source, start DESC)")
            if (store.get(TABLE) != VERSION) { db.run("DELETE FROM list"); db.run("UPDATE fields SET applied = NULL WHERE kind = 'trip'"); store.set(TABLE, VERSION) }
        }
    }

    // ---- As sync sees it ----

    override val keepsHeld get() = true
    override val kinds = listOf(Things.DEVICE, Things.VEHICLE, Things.TAG, Things.ZONE, Things.ROAD, Things.SIGHTING, Things.VIEW, Things.ADAPTERS, Engine.TRIP)

    override suspend fun notice(store: Store) = db.tx {
        store.edit(Things.DEVICE, store.device, "name", NAME)
        store.edit(Things.DEVICE, store.device, "app", "desktop")
    }

    override suspend fun content(store: Store, trip: String, blob: String): String? = store.held(blob)
    override suspend fun renew(store: Store, trip: String) {}

    private fun drive(f: Map<String, Field>): DriveRef? {
        val drive = f[TripFields.DRIVE]?.value?.let(DriveRef::of) ?: return null
        return f[TripFields.FIT]?.value?.let(DriveRef::of)?.takeIf { it.gps == drive.gps && it.ver > drive.ver } ?: drive
    }

    /** Everything, also what is not shown: this is a whole backup of its own. */
    override suspend fun needs(store: Store, trip: String): Set<String> {
        val f = store.fields(Engine.TRIP, trip)
        return listOfNotNull(f[TripFields.DRIVE], f[TripFields.FIT]).mapNotNull { DriveRef.of(it.value)?.body }.toSet() + f[TripFields.RAW]?.value.orEmpty().split(' ').filter { it.isNotEmpty() }
    }

    override suspend fun take(store: Store, kind: String, id: String, content: (String) -> String?): Taken {
        if (kind != Engine.TRIP) { settled(kind, id); if (kind == Things.VEHICLE) relist(id); return Taken.DONE }
        needs(store, id).forEach { blob -> if (!store.holds(blob)) store.hold(blob, content(blob) ?: return Taken.LATER) }
        db.tx { list(id); settled(kind, id) }
        return Taken.DONE
    }

    private fun settled(kind: String, id: String) = db.run("UPDATE fields SET seen = value, applied = clock WHERE kind = ? AND id = ?", kind, id)

    /** What counts as a hard stop depends on the vehicle. */
    private fun relist(vehicle: String) = db.list("SELECT id FROM list WHERE vehicle = ?", vehicle.toLongOrNull()) { it.text(0)!! }.forEach { db.tx { list(it) } }

    // ---- The list ----

    private fun list(id: String) {
        val f = store.fields(Engine.TRIP, id)
        val segs = if (f[TripFields.DELETED]?.value == "1") emptyList() else drive(f)?.let { store.held(it.body) }?.let(Content::decode).orEmpty().filter { it.end > it.start }
        val was = db.list("SELECT id FROM list WHERE twin = ?", id) { it.text(0)!! }
        if (segs.isEmpty()) {
            db.run("DELETE FROM list WHERE id = ?", id)
            was.forEach { db.run("UPDATE list SET twin = NULL WHERE id = ?", it) }
            return
        }
        val (vehicleId, passenger) = TripFields.vehicleOf(f[TripFields.VEHICLE]?.value)
        val vehicle = Garage.of(vehicles(), vehicleId)
        val s = StatsCalculator.compute(segs, vehicle)
        val obd = ObdStats.compute(segs)
        val tags = TripFields.tags(f)
        val a = f[TripFields.START]?.value
        val b = f[TripFields.END]?.value
        val note = f[TripFields.NOTE]?.value.orEmpty()
        val first = segs.first().data.route
        val last = segs.last().data.route
        val date = Instant.ofEpochMilli(s.start).atZone(zone).toLocalDate()
        db.run(
            "INSERT OR REPLACE INTO list VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NULL, ?, ?, ?, ?, ?, ?, ?)",
            id, s.start, s.end, s.distanceM, s.movingMs, s.maxSpeed.toDouble(), a, b, note, tags.joinToString("\n", "\n", "\n"), vehicleId, if (passenger) 1 else 0,
            f[TripFields.SOURCE]?.value.orEmpty(), obd?.fuel?.toDouble()?.takeIf { it > 0 && it.isFinite() }, s.hardBrakes + s.hardAccels, pack(outline(segs)),
            first.lat.firstOrNull() ?: 0.0, first.lon.firstOrNull() ?: 0.0, last.lat.lastOrNull() ?: 0.0, last.lon.lastOrNull() ?: 0.0,
            TripSearch.normal(listOfNotNull(a, b, note, vehicle.name).plus(tags).joinToString(" ")), date.toString().take(7),
        )
        // The same drive from another device: both stay, the better one counts.
        for (o in db.list("SELECT id, start, stop FROM list WHERE id != ? AND start < ? AND stop > ? AND start > ?", id, s.end, s.start, s.start - DAY) { Triple(it.text(0)!!, it.long(1), it.long(2)) }) {
            if (!SameDrive.shareTime(s.start, s.end, o.second, o.third)) continue
            val g = store.fields(Engine.TRIP, o.first)
            if (f[TripFields.SEPARATE]?.value == "1" || g[TripFields.SEPARATE]?.value == "1") { db.run("UPDATE list SET twin = NULL WHERE id = ? AND twin = ?", o.first, id); continue }
            val other = drive(g)?.let { store.held(it.body) }?.let(Content::decode) ?: continue
            if (!SameDrive.likely(segs, other)) continue
            fun weight(i: String, x: List<Segment>) = SameDrive.Weight(i, x.sumOf { y -> if (y.data.obd != null) y.durationMs else 0L }.toDouble() / x.sumOf { it.durationMs }.coerceAtLeast(1), x.sumOf { it.durationMs })
            if (SameDrive.better(weight(id, segs), weight(o.first, other))) db.run("UPDATE list SET twin = ? WHERE id = ?", id, o.first)
            else db.run("UPDATE list SET twin = ? WHERE id = ?", o.first, id)
        }
    }

    /** At most [LINE] points: enough for the small picture in the list. */
    private fun outline(segs: List<Segment>): DoubleArray {
        val lat = segs.flatMap { it.data.route.lat.asList() }
        val lon = segs.flatMap { it.data.route.lon.asList() }
        val keep = Simplifier.thin(lat.size, LINE)
        return DoubleArray(keep.size * 2) { if (it % 2 == 0) lat[keep[it / 2]] else lon[keep[it / 2]] }
    }
    private fun pack(d: DoubleArray): ByteArray = ByteBuffer.allocate(d.size * 8).also { b -> d.forEach(b::putDouble) }.array()
    private fun unpack(b: ByteArray?): DoubleArray = b?.let { ByteBuffer.wrap(it).let { x -> DoubleArray(b.size / 8) { x.getDouble() } } } ?: DoubleArray(0)

    private fun real(r: Row, i: Int): Double? = if (r.isNull(i)) null else r.text(i)!!.toDouble()
    private fun row(r: Row) = TripRow(
        r.text(0)!!, r.long(1), r.long(2), real(r, 3)!!, r.long(4), real(r, 5)!!, r.text(6), r.text(7), r.text(8).orEmpty(), r.text(9).orEmpty().split('\n').filter { it.isNotEmpty() },
        if (r.isNull(10)) null else r.long(10), r.long(11) == 1L, r.text(12).orEmpty(), real(r, 13), r.long(14).toInt(), r.text(15), unpack(r.bytes(16)), real(r, 17)!!, real(r, 18)!!, real(r, 19)!!, real(r, 20)!!,
    )

    private fun where(f: Filter): Pair<String, List<Any?>> {
        val w = ArrayList<String>()
        val a = ArrayList<Any?>()
        fun add(sql: String, vararg v: Any?) { w += sql; a.addAll(v) }
        TripSearch.normal(f.text).split(' ').filter { it.isNotBlank() }.forEach { add("instr(words, ?) > 0", it) }
        f.device?.let { add("source = ?", it) }
        f.from?.let { add("start >= ?", it.atStartOfDay(zone).toInstant().toEpochMilli()) }
        f.to?.let { add("start < ?", it.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()) }
        f.tag?.let { add("instr(tags, ?) > 0", "\n$it\n") }
        f.place?.let { id -> places().firstOrNull { it.id == id } }?.zone?.let { z ->
            // A box around the place; what lies in its corners is told apart by [near].
            val dLat = z.radiusM / 111_000.0
            val dLon = dLat / kotlin.math.cos(Math.toRadians(z.lat)).coerceAtLeast(0.01)
            add("((lat_a BETWEEN ? AND ? AND lon_a BETWEEN ? AND ?) OR (lat_b BETWEEN ? AND ? AND lon_b BETWEEN ? AND ?))", z.lat - dLat, z.lat + dLat, z.lon - dLon, z.lon + dLon, z.lat - dLat, z.lat + dLat, z.lon - dLon, z.lon + dLon)
        }
        return (if (w.isEmpty()) "" else " WHERE " + w.joinToString(" AND ")) to a
    }

    private fun near(z: BackupZone, t: TripRow) = Geo.distance(z.lat, z.lon, t.startLat, t.startLon) <= z.radiusM || Geo.distance(z.lat, z.lon, t.endLat, t.endLon) <= z.radiusM

    fun trips(f: Filter, limit: Int = PAGE, offset: Int = 0): List<TripRow> {
        val (w, a) = where(f)
        val z = f.place?.let { id -> places().firstOrNull { it.id == id }?.zone }
        return db.list("SELECT * FROM list$w ORDER BY start DESC LIMIT ? OFFSET ?", *a.toTypedArray(), limit, offset, read = ::row).filter { z == null || near(z, it) }
    }

    fun count(f: Filter): Int { val (w, a) = where(f); return db.count("SELECT count(*) FROM list$w", *a.toTypedArray()).toInt() }
    fun trip(id: String): TripRow? = db.one("SELECT * FROM list WHERE id = ?", id, read = ::row)

    fun open(id: String): TripPage? {
        val row = trip(id) ?: return null
        val f = store.fields(Engine.TRIP, id)
        val segs = drive(f)?.let { store.held(it.body) }?.let(Content::decode)?.filter { it.end > it.start } ?: return null
        val twin = (row.twin ?: db.one("SELECT id FROM list WHERE twin = ?", id) { it.text(0) })?.let(::trip)
        return TripPage(row, segs, Garage.of(vehicles(), row.vehicle), ObdStats.compute(segs), twin, f)
    }

    fun raw(id: String): List<TripRaw> = store.field(Engine.TRIP, id, TripFields.RAW)?.value.orEmpty().split(' ').filter { it.isNotEmpty() }.mapNotNull { store.held(it)?.let(Content::decodeRaw) }

    /** Totals per month, the newest last. A drive that two devices recorded counts once, and none as a passenger does not count here either. */
    fun months(device: String? = null): List<Total> = totals("month", device)
    fun byVehicle(): List<Total> = totals("vehicle", null)
    private fun totals(by: String, device: String?): List<Total> = db.list(
        "SELECT $by, count(*), sum(distance), sum(moving), total(fuel), total(CASE WHEN fuel IS NOT NULL THEN distance END), sum(hard) FROM list WHERE twin IS NULL${if (device != null) " AND source = ?" else ""} GROUP BY $by ORDER BY $by",
        *listOfNotNull(device).toTypedArray(),
    ) { Total(it.text(0).orEmpty(), it.long(1).toInt(), real(it, 2)!!, it.long(3), real(it, 4)!!, real(it, 5)!!, it.long(6).toInt()) }

    val twins: Int get() = db.count("SELECT count(*) FROM list WHERE twin IS NOT NULL").toInt()

    // ---- Places, tags, vehicles, devices ----

    private fun <T : Any> all(kind: String, s: kotlinx.serialization.KSerializer<T>): List<Pair<String, T>> = store.ids(kind).mapNotNull { id ->
        val f = store.fields(kind, id)
        if (f[TripFields.DELETED]?.value == "1") null else Things.of(s, f.filterKeys { it != TripFields.DELETED }.mapValues { it.value.value })?.let { id to it }
    }

    fun places(): List<Place> = all(Things.ZONE, BackupZone.serializer()).map { Place(it.first, it.second) }.sortedBy { it.zone.name.lowercase() }
    fun vehicles(): List<Vehicle> = all(Things.VEHICLE, Vehicle.serializer()).map { it.second }.sortedBy { it.id }
    fun tags(): List<String> = (store.ids(Things.TAG).filter { store.field(Things.TAG, it, TripFields.DELETED)?.value != "1" }.mapNotNull { store.field(Things.TAG, it, "name")?.value } +
        db.list("SELECT DISTINCT tags FROM list") { it.text(0).orEmpty().split('\n') }.flatten()).filter { it.isNotEmpty() }.distinctBy(Things::tagId).sortedBy { it.lowercase() }

    fun devices(): List<DeviceRow> {
        val trips = db.list("SELECT source, count(*), max(start) FROM list GROUP BY source") { it.text(0).orEmpty() to (it.long(1).toInt() to it.long(2)) }.toMap()
        val peers = store.peers().associateBy { it.device }
        return (store.ids(Things.DEVICE) + peers.keys + trips.keys).distinct().map { id ->
            DeviceRow(id, deviceName(id), store.field(Things.DEVICE, id, "app")?.value.orEmpty(), trips[id]?.first ?: 0, trips[id]?.second ?: 0, id == store.device, peers[id]?.seq ?: 0)
        }.filter { it.here || it.trips > 0 || it.app != "desktop" } // a desktop from before a restore is not another one
            .sortedByDescending { it.lastTrip }
    }
    fun deviceName(id: String): String = store.field(Things.DEVICE, id, "name")?.value ?: store.peer(id)?.name ?: if (id.isEmpty()) "Not known" else "Device ${id.take(6)}"

    /** Trips deleted on a phone. Here they are only hidden: what was recorded is kept. */
    fun deleted(): List<String> = db.list("SELECT id FROM fields WHERE kind = 'trip' AND field = 'deleted' AND value = '1'") { it.text(0)!! }

    // ---- Editing ----

    private fun edit(id: String, field: String, value: String) = db.tx { store.edit(Engine.TRIP, id, field, value); list(id) }
    fun setNote(id: String, note: String) = edit(id, TripFields.NOTE, note)
    fun setTag(id: String, tag: String, on: Boolean) {
        val name = tag.trim()
        if (name.isEmpty()) return
        db.tx {
            if (on) { val known = store.field(Things.TAG, Things.tagId(name), "name"); if (known == null) store.edit(Things.TAG, Things.tagId(name), "name", name) }
            edit(id, TripFields.TAG + Things.tagId(name), if (on) store.field(Things.TAG, Things.tagId(name), "name")!!.value else "")
        }
    }
    fun setPlaces(id: String, from: String, to: String) = db.tx {
        val t = trip(id)
        if (from.isNotBlank() && from.trim() != t?.from) store.edit(Engine.TRIP, id, TripFields.START, from.trim())
        if (to.isNotBlank() && to.trim() != t?.to) store.edit(Engine.TRIP, id, TripFields.END, to.trim())
        list(id)
    }
    fun setVehicle(id: String, vehicle: Long?, passenger: Boolean) = edit(id, TripFields.VEHICLE, TripFields.vehicle(vehicle, passenger))
    /** Two drives after all, not one recorded twice. */
    fun setSeparate(id: String, on: Boolean) = edit(id, TripFields.SEPARATE, if (on) "1" else "0")
    fun bringBack(id: String) = edit(id, TripFields.DELETED, "0")

    fun savePlace(id: String?, z: BackupZone) = db.tx {
        val gid = id ?: Store.newDevice()
        Things.fields(BackupZone.serializer(), z).forEach { (k, v) -> store.edit(Things.ZONE, gid, k, v) }
        if (store.field(Things.ZONE, gid, TripFields.DELETED)?.value == "1") store.edit(Things.ZONE, gid, TripFields.DELETED, "0")
    }
    fun deletePlace(id: String) = store.edit(Things.ZONE, id, TripFields.DELETED, "1")

    /** Whole, by SQLite's own check and by the number of trips and drives. Null: fine. */
    fun check(): String? {
        db.one("PRAGMA quick_check(1)") { it.text(0) }.let { if (it != "ok") return "The database is damaged." }
        val trips = store.ids(Engine.TRIP).filter { store.field(Engine.TRIP, it, TripFields.DELETED)?.value != "1" }
        val missing = trips.count { id -> drive(store.fields(Engine.TRIP, id))?.let { !store.holds(it.body) } != false }
        return if (missing > 0) "$missing trips are not complete." else null
    }

    override fun close() = db.close()

    companion object {
        const val PAGE = 60
        private const val LINE = 60
        private const val DAY = 86_400_000L
        private const val TABLE = "listVersion"
        /** Raised when the list's columns, or how they are worked out, change: it is then made again. */
        private const val VERSION = "1"
        val NAME: String get() = "Desktop (" + (runCatching { File("/etc/hostname").readText().trim() }.getOrNull()?.ifBlank { null } ?: "Linux") + ")"
    }
}
