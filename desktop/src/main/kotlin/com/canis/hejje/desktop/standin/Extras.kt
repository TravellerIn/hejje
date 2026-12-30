package com.canis.hejje.data

import com.canis.hejje.AppContainer
import com.canis.hejje.domain.DriveLight
import com.canis.hejje.domain.ExtraSums
import com.canis.hejje.domain.Extras
import com.canis.hejje.domain.Gpx
import com.canis.hejje.domain.DrivePoints
import com.canis.hejje.domain.Saved
import com.canis.hejje.domain.Zone
import com.canis.hejje.data.Weather
import com.canis.hejje.ui.detail.WildState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.withContext

/**
 * What the phones keep with each trip. What no phone has looked up yet is looked up here for showing it, if the
 * settings let the desktop ask; it is never sent to the phones, for which each of them asks itself.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ExtrasStore(private val c: AppContainer) {
    private val library get() = c.desk.library
    val changes: Flow<Any> = c.read { library.extraRefs() }

    fun observe(tripId: Long, kinds: List<String> = Extras.KINDS): Flow<Map<String, Saved>> =
        c.fresh { library.idOf(tripId)?.let(library::extras).orEmpty().filterKeys { it in kinds } }.transformLatest { had ->
            emit(had)
            val left = kinds - had.keys - Extras.ROAD
            if (left.isEmpty()) return@transformLatest
            val trip = c.trips.trip(tripId) ?: return@transformLatest
            val segments = c.trips.segments(tripId).ifEmpty { return@transformLatest }
            val s = c.settings.current
            val hidden = c.db.zones().all().filter { it.hide }.map { Zone(it.lat, it.lon, it.radiusM) }
            val pieces = Gpx.pointsOf(segments, hidden)
            var now = had
            suspend fun add(kind: String, body: String) {
                now = now + (kind to Saved(kind, Extras.DONE, "", System.currentTimeMillis(), Extras.VERSION, trip.startTime, trip.endTime, 0, body))
                emit(now)
            }
            if (Extras.LAND in left) add(Extras.LAND, ExtraForm.spansJson(Extras.joined(segments.flatMap { Extras.landscapes(it, c.landscapes) })))
            if (Extras.WEATHER in left && s.mapWeather) DrivePoints.points(pieces).takeIf { it.isNotEmpty() }?.let { Weather.keep(c.http, c.weatherDir, it) }?.let { add(Extras.WEATHER, ExtraForm.hoursJson(it)) }
            if (Extras.GROUND in left && s.mapLand) {
                val scene = DriveLight.scene(pieces.map { p -> p.map { DriveLight.At(it.lat, it.lon, it.time) } }, null)?.takeIf { it.samples.isNotEmpty() }
                if (scene != null) try {
                    add(Extras.GROUND, ExtraForm.cutsJson(c.landTiles.ground(DriveLight.around(scene.samples), scene.box, scene.samples[scene.samples.size / 2].time).cuts))
                } catch (e: CancellationException) { throw e } catch (_: Exception) {} // offline: the usual season stays
            }
            if (Extras.WILD in left && s.mapWildlife) WildState.of(c, segments, s.mapLand).collect { add(Extras.WILD, ExtraForm.wildJson(it.saved())) }
        }.flowOn(Dispatchers.Default)

    private var read = HashMap<String, Any?>()

    suspend fun sums(trips: Map<Long, Pair<Long, Long>>): ExtraSums = withContext(Dispatchers.IO) {
        val refs = library.extraRefs().mapKeys { numberOf(it.key) }
        synchronized(this@ExtrasStore) {
            ExtraForm.summed(trips) { id, kind ->
                refs[id]?.get(kind)?.let { r -> Triple(r.from, r.to, read.getOrPut("${r.state} ${r.body}") { runCatching { ExtraForm.parts(r.saved(kind, library.body(r))) }.getOrNull() }) }
            }
        }
    }
    private fun numberOf(id: String) = com.canis.hejje.desktop.numberOf(id)
}
