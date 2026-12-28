package com.canis.hejje.data

import androidx.room.withTransaction
import com.canis.hejje.data.db.ExtraDue
import com.canis.hejje.data.db.ExtraMark
import com.canis.hejje.data.db.ExtraProgress
import com.canis.hejje.data.db.HejjeDb
import com.canis.hejje.data.ExtraForm.CUTS
import com.canis.hejje.data.ExtraForm.HOURS
import com.canis.hejje.data.ExtraForm.SPANS
import com.canis.hejje.data.ExtraForm.wild
import com.canis.hejje.data.ExtraForm.wildJson
import com.canis.hejje.data.db.TripEntity
import com.canis.hejje.data.db.TripExtraEntity
import com.canis.hejje.domain.ExtraSums
import com.canis.hejje.domain.Extras
import com.canis.hejje.domain.HejjeJson
import com.canis.hejje.domain.Saved
import com.canis.hejje.domain.SavedWild
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer

/** The same row for another trip. */
internal fun TripExtraEntity.of(trip: Long, fromTime: Long = this.fromTime, toTime: Long = this.toTime, version: Int = this.version, body: ByteArray? = this.body, state: Int = this.state, source: String = this.source, again: Long = this.again) =
    TripExtraEntity(0, trip, kind, state, source, fetchedAt, version, fromTime, toTime, again, body)

/** What is kept with each trip beyond its recording, see [Extras]. */
class ExtrasStore(private val db: HejjeDb) {
    private val dao = db.extras()

    /** What is known of a trip that covers all of it, as it is now; the kinds that are not known yet are missing. */
    fun observe(tripId: Long, kinds: List<String> = Extras.KINDS): Flow<Map<String, Saved>> = dao.observe(tripId, kinds)
        .distinctUntilChanged { a, b -> a.map { it.id }.toSet() == b.map { it.id }.toSet() }
        .map { rows -> rows.filter { it.state == Extras.DONE || it.state == Extras.NOTHING }.mapNotNull { runCatching { saved(it) }.getOrNull() }.associateBy { it.kind } }.flowOn(Dispatchers.Default)

    suspend fun of(tripId: Long): List<Saved> = withContext(Dispatchers.Default) { dao.of(tripId).filter { it.state != Extras.WAITING }.mapNotNull { runCatching { saved(it) }.getOrNull() } }
    suspend fun marks(): List<ExtraMark> = dao.marks()
    suspend fun row(id: Long): Saved? = dao.row(id)?.let(::saved)

    /** Trips with something to work out, the newest first. */
    suspend fun due(kinds: List<String>, since: Long = 0, now: Long = System.currentTimeMillis()): List<ExtraDue> = dao.due(kinds, since, now, Extras.VERSION)
    /** Whether [d] still waits: another may have done it, and the trip may be another one by now. */
    suspend fun isDue(d: ExtraDue, now: Long = System.currentTimeMillis()): Boolean {
        val t = db.trips().trip(d.tripId) ?: return false
        return t.startTime == d.startTime && t.endTime == d.endTime && dao.one(d.tripId, d.kind)?.let(::light)?.due(t.startTime, t.endTime, now) != false
    }
    fun progress(kinds: List<String>): Flow<ExtraProgress> = dao.progress(kinds, System.currentTimeMillis(), Extras.VERSION)
    /** Tells that something came in, whatever it is. */
    val changes: Flow<Any> = dao.observeIds(LISTED)

    /**
     * Keeps [new] in place of what was there: all of it or nothing. False when the trip is gone, or is no longer
     * the drive from [start] to [end] it was worked out for.
     */
    suspend fun put(tripId: Long, start: Long, end: Long, new: Saved): Boolean {
        val row = withContext(Dispatchers.Default) { row(tripId, new) }
        return db.withTransaction {
            val t = db.trips().trip(tripId) ?: return@withTransaction false
            if (t.startTime != start || t.endTime != end) return@withTransaction false
            val here = dao.one(tripId, new.kind)
            // Nothing can be made of it now: what was known before is worth more.
            if (new.state == Extras.UNREADABLE && here != null && (here.state == Extras.DONE || here.state == Extras.NOTHING)) return@withTransaction false
            // What was found stays when nothing is found later. It was looked at, so it does not wait any more.
            val stays = new.state == Extras.NOTHING && here?.state == Extras.DONE && here.version >= new.version && light(here).fits(start, end)
            dao.put(if (stays) here!!.of(tripId, again = new.again) else row)
            true
        }
    }

    /** From a backup or another device: taken where it says more than what is here. True when something was. */
    suspend fun take(tripId: Long, list: List<Saved>): Boolean = db.withTransaction {
        val t = db.trips().trip(tripId) ?: return@withTransaction false
        val here = dao.of(tripId).associateBy { it.kind }
        var took = false
        for (s in list) if (Extras.better(s, here[s.kind]?.let(::light), t.startTime, t.endTime)) { dao.put(row(tripId, s)); took = true }
        took
    }

    /** With the land looked at again, the wild parts are more than the reserves. */
    suspend fun redoWild(without: String) = dao.redoWild(without)

    // ---- For Insights ----

    private val lock = Mutex()
    private var read = HashMap<Long, Any?>()

    /** The kinds of road, the landscapes and the wild land of [trips] (id to start and end) together. */
    suspend fun sums(trips: Map<Long, Pair<Long, Long>>): ExtraSums = lock.withLock {
        withContext(Dispatchers.Default) {
            val now = HashMap<Long, Any?>()
            val byTrip = HashMap<Long, HashMap<String, Pair<ExtraMarkLight, Any?>>>()
            for (m in dao.light(LISTED)) {
                // Stopped while reading is not unreadable: that would be remembered, and the trip left out from then on.
                val v = if (m.id in read) read[m.id] else runCatching { dao.row(m.id)?.let(::saved)?.let(ExtraForm::parts) }.onFailure { if (it is CancellationException) throw it }.getOrNull()
                now[m.id] = v
                byTrip.getOrPut(m.tripId) { HashMap() }[m.kind] = ExtraMarkLight(m.fromTime, m.toTime) to v
            }
            read = now
            ExtraForm.summed(trips) { id, kind -> byTrip[id]?.get(kind)?.let { (m, v) -> Triple(m.from, m.to, v) } }
        }
    }

    private class ExtraMarkLight(val from: Long, val to: Long)

    companion object {
        private val LISTED = listOf(Extras.ROAD, Extras.LAND, Extras.WILD)
        private fun light(e: TripExtraEntity) = Saved(e.kind, e.state, e.source, e.fetchedAt, e.version, e.fromTime, e.toTime, e.again)
        fun saved(e: TripExtraEntity) = light(e).copy(body = e.body?.let(Codec::gunzip))
        private fun row(trip: Long, s: Saved) = TripExtraEntity(0, trip, s.kind, s.state, s.source, s.fetchedAt, s.version, s.from, s.to, s.again, s.body?.let(Codec::gzip))

        /**
         * What two trips that become one know together: of each only what lies in it as it is now, after a trim or a split.
         * Where one of them does not know all of itself, what is known is kept, but not as if it were the whole: it
         * covers nothing then, and is looked up anew. Null when neither knows anything.
         */
        internal fun joined(a: TripExtraEntity?, b: TripExtraEntity?, first: TripEntity, second: TripEntity): TripExtraEntity? {
            val parts = listOfNotNull(a?.let { it to first }, b?.let { it to second }).filter { (e, _) -> e.state == Extras.DONE || e.state == Extras.NOTHING }
            val x = parts.firstOrNull()?.first ?: return null
            val whole = parts.size == 2 && parts.all { (e, t) -> light(e).fits(t.startTime, t.endTime) }
            // The wild parts are measured, and one may go on from the first into the second: worked out anew, and shown until then.
            val version = if (x.kind == Extras.WILD) 0 else parts.minOf { it.first.version }
            fun put(state: Int, body: ByteArray?, whole: Boolean) = x.of(
                0, if (whole) first.startTime else 0, if (whole) second.endTime else 0, version, body, state,
                parts.map { it.first.source }.filter { it.isNotEmpty() }.distinct().joinToString(", "), parts.map { it.first.again }.filter { it > 0 }.minOrNull() ?: 0,
            )
            if (parts.all { it.first.state == Extras.NOTHING }) return put(Extras.NOTHING, null, whole)
            fun <T> both(s: KSerializer<List<T>>, none: (TripEntity) -> List<T> = { emptyList() }, own: (List<T>, TripEntity) -> List<T>) = parts.flatMap { (e, t) ->
                if (e.state == Extras.NOTHING) none(t) else own(e.body?.let { HejjeJson.decodeFromString(s, Codec.gunzip(it)) }.orEmpty(), t)
            }
            return try {
                when (x.kind) {
                    Extras.WEATHER -> put(Extras.DONE, Codec.gzip(ExtraForm.hoursJson(both(HOURS) { l, t -> l.filter { it.time * 1000 in t.startTime - HOUR_MS..t.endTime } }.distinctBy { it.time })), whole)
                    // Their pictures overlap: kept, but drawn anew before they are shown.
                    Extras.GROUND -> put(Extras.DONE, Codec.gzip(ExtraForm.cutsJson(both(CUTS) { l, _ -> l }.distinctBy { listOf(it.south, it.west, it.north, it.east, it.soft) })), false)
                    Extras.WILD -> {
                        val w = parts.mapNotNull { (e, t) -> wild(e.body?.let(Codec::gunzip))?.let { it to t } }
                        val places = w.flatMap { (s, t) -> s.places.filter { it.t.isNotEmpty() && it.t.first() < t.endTime && it.t.last() > t.startTime } }.distinctBy { it.t }
                        put(Extras.DONE, Codec.gzip(wildJson(SavedWild(w.firstOrNull()?.first?.month ?: 1, places))), whole)
                    }
                    // Nothing found on one of them is a way of which nothing is known, not no way.
                    else -> put(Extras.DONE, Codec.gzip(ExtraForm.spansJson(both(SPANS, { listOf(Extras.Span(it.startTime, it.endTime, Extras.UNKNOWN, it.distanceM)) }) { l, t -> Extras.clip(l, t.startTime, t.endTime) })), whole)
                }
            } catch (_: IllegalArgumentException) {
                x.of(0, 0, 0) // one of them cannot be read
            } catch (_: java.io.IOException) {
                x.of(0, 0, 0)
            }
        }

        private const val HOUR_MS = 3_600_000L
    }
}
