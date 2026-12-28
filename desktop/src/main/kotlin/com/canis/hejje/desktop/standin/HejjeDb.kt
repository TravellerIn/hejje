package com.canis.hejje.data.db

import com.canis.hejje.AppContainer
import com.canis.hejje.desktop.Library
import com.canis.hejje.desktop.numberOf
import com.canis.hejje.domain.BackupZone
import com.canis.hejje.sync.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext

class HejjeDb(container: AppContainer) {
    private val zones = Zones(container)
    private val segments = Segments()
    fun zones() = zones
    fun roadSegments() = segments

    class Zones(private val container: AppContainer) {
        private val all: Flow<List<ZoneEntity>> = container.read {
            container.desk.library.places().map { p -> p.zone.let { ZoneEntity(numberOf(p.id), it.name, it.lat, it.lon, it.radiusM, it.icon, it.hide, it.tag, it.rating, it.purpose) } }
        }
        fun observe() = all
        suspend fun all() = all.first()
        private suspend fun edit(change: (Library) -> Unit) = withContext(Dispatchers.IO) { change(container.desk.library); container.desk.changed() }
        /** One just deleted keeps its id, so that taking it back is not a second place. */
        private val ids = java.util.concurrent.ConcurrentHashMap<Long, String>()
        private fun Library.id(number: Long) = places().firstOrNull { numberOf(it.id) == number }?.id ?: ids[number]

        suspend fun upsert(z: ZoneEntity) = edit { l ->
            l.savePlace(if (z.id == 0L) Store.newDevice() else l.id(z.id), BackupZone(z.name, z.lat, z.lon, z.radiusM, z.icon, z.hide, z.tag, z.rating, z.purpose))
        }
        suspend fun delete(number: Long) = edit { l -> l.id(number)?.let { ids[number] = it; l.deletePlace(it) } }
    }

    /** Saved segments are shown on the phones only. */
    class Segments { fun observe(): Flow<List<RoadSegmentEntity>> = flowOf(emptyList()) }
}
