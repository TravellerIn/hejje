package com.canis.hejje.data

import com.canis.hejje.data.db.HejjeDb
import com.canis.hejje.data.db.MomentEntity
import com.canis.hejje.domain.Moment
import com.canis.hejje.domain.Moments
import com.canis.hejje.domain.Segment
import com.canis.hejje.obd.ObdSample
import com.canis.hejje.recording.LiveState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.util.UUID

/** The moments the user marked: made with one tap, said more about later. */
class MomentStore(private val db: HejjeDb, private val clock: () -> Long = System::currentTimeMillis) {
    val all: Flow<List<Moment>> = db.moments().observe().map { l -> l.map { it.toMoment() } }

    /** The user's own kinds, the latest used first: from moments, then from the stops named before there were moments. */
    val ownKinds: Flow<List<String>> = combine(db.moments().observe(), db.zones().observe()) { m, z -> Moments.own(m.map { it.kind } + z.sortedByDescending { it.id }.mapNotNull { it.purpose }) }

    /**
     * Marks the moment of the drive in [live] at its own time [at]. A position or a reading that is not from then is
     * left out: the place is filled in from the drive once that is saved ([fill]).
     */
    suspend fun mark(at: Long, live: LiveState?, obd: ObdSample? = null): String {
        val fix = live?.last?.takeIf { live.hasFix && at - it.t in -FRESH_MS..FRESH_MS }
        return add(at, fix?.lat, fix?.lon, speed = live?.speed?.takeIf { fix != null && !live.gap }, rpm = obd?.rpm?.takeIf { !it.isNaN() })
    }

    suspend fun add(at: Long, lat: Double?, lon: Double?, kind: String = Moments.UNSAID, name: String = "", note: String = "", speed: Float? = null, rpm: Float? = null): String {
        val uuid = UUID.randomUUID().toString()
        val now = clock()
        db.moments().upsert(MomentEntity(0, uuid, Moments.kindOf(kind), name.trim().take(Moments.MAX_NAME), note.trim().take(Moments.MAX_NOTE), lat, lon, at, speed, rpm, now, now))
        return uuid
    }

    /** Says what it was. */
    suspend fun edit(uuid: String, kind: String, name: String, note: String) {
        val m = db.moments().byUuid(uuid) ?: return
        val new = m.copy(kind = Moments.kindOf(kind), name = name.trim().take(Moments.MAX_NAME), note = note.trim().take(Moments.MAX_NOTE))
        if (new != m) db.moments().upsert(new.copy(editedAt = clock()))
    }

    /** Returns how to take it back. */
    suspend fun delete(uuid: String): (suspend () -> Unit)? {
        val m = db.moments().byUuid(uuid) ?: return null
        db.moments().delete(uuid)
        return { db.moments().upsert(m) }
    }

    /** Gives the moments of a drive that have no place yet the one the drive was at. */
    suspend fun fill(segments: List<Segment>) {
        if (segments.isEmpty()) return
        for (m in db.moments().withoutPlace(segments.minOf { it.start }, segments.maxOf { it.end })) {
            Moments.placeAt(segments, m.time)?.let { (lat, lon) -> db.moments().place(m.uuid, lat, lon) }
        }
    }

    companion object {
        /** Older than this, a position is not where the moment was. */
        const val FRESH_MS = 15_000L
    }
}
