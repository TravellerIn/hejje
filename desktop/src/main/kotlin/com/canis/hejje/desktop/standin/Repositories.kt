package com.canis.hejje.data

import com.canis.hejje.AppContainer
import com.canis.hejje.data.db.TagEntity
import com.canis.hejje.data.db.TripEntity
import com.canis.hejje.data.db.TripWithTags
import com.canis.hejje.desktop.Desk
import com.canis.hejje.desktop.numberOf
import com.canis.hejje.domain.Segment
import com.canis.hejje.domain.TripTrack
import com.canis.hejje.sync.Things
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.util.Locale

/** What an edit replaced. On the desktop each edit offers its own way back. */
class Undo(val back: suspend () -> Unit)

class TripRepository(private val container: AppContainer) {
    private val library get() = container.desk.library

    val trips: Flow<List<TripWithTags>> = container.read { library.everything() }
    val tags: Flow<List<TagEntity>> = container.read { library.tags().map { TagEntity(numberOf(Things.tagId(it)), it) } }

    suspend fun undo(u: Undo) = u.back()
    suspend fun latest(): TripEntity? = trips.first().firstOrNull()?.trip
    suspend fun segments(id: Long): List<Segment> = withContext(Dispatchers.IO) { library.idOf(id)?.let(library::segments).orEmpty() }

    /** Every drive, each read only when it is asked for: years of them do not fit in memory at once. */
    suspend fun tracks(): List<TripTrack> {
        val all = trips.first()
        return object : AbstractList<TripTrack>() {
            override val size get() = all.size
            override fun get(index: Int) = all[index].trip.let { TripTrack(it.id, library.segments(it.uuid)) }
        }
    }
}

class SettingsStore(private val desk: Desk, val data: StateFlow<SettingsData>) {
    val current: SettingsData get() = data.value
    suspend fun update(change: (SettingsData) -> SettingsData) {
        val s = change(current)
        desk.set { it.copy(miles = s.miles, theme = s.theme, bySpeed = s.routeBySpeed, byFuel = s.routeByFuel, engine = s.showEngine) }
    }
}

/** Names of places. The desktop asks nobody: it knows the names the trips already have. */
class PlaceRepository(private val trips: TripRepository) {
    private var known: Pair<List<TripWithTags>, Map<String, String>>? = null

    suspend fun cached(lat: Double, lon: Double): String? {
        val all = trips.trips.first()
        val names = known?.takeIf { it.first === all }?.second ?: withContext(Dispatchers.Default) {
            HashMap<String, String>().apply {
                for (t in all) { t.trip.startPlace?.let { put(keyOf(t.trip.startLat, t.trip.startLon), it) }; t.trip.endPlace?.let { put(keyOf(t.trip.endLat, t.trip.endLon), it) } }
            }
        }.also { known = all to it }
        return names[keyOf(lat, lon)]
    }
    suspend fun name(lat: Double, lon: Double): String? = cached(lat, lon)

    companion object { fun keyOf(lat: Double, lon: Double): String = String.format(Locale.US, "%.3f,%.3f", lat, lon) }
}
