package com.canis.hejje.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.canis.hejje.HejjeApp
import com.canis.hejje.data.db.HejjeDb
import com.canis.hejje.domain.DriveSim
import com.canis.hejje.domain.Segment
import com.canis.hejje.domain.TripRaw
import com.canis.hejje.domain.Zone
import com.canis.hejje.domain.roads.TileKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue

/** Two things at the same moment: whatever the order, nothing of either is lost. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RaceTest {
    private val app: HejjeApp get() = ApplicationProvider.getApplicationContext()
    private val name = "race.db"
    // On disk: a database in memory has one connection, and would hide a race.
    private val db = HejjeDb.create(ApplicationProvider.getApplicationContext<Context>(), name = name)
    private val trips = TripRepository(db)

    @After fun close() { db.close(); app.getDatabasePath(name).parentFile!!.listFiles()!!.filter { it.name.startsWith("race") }.forEach { it.delete() } }

    private suspend fun drive(uuid: String, minutesAgo: Long = 100): Long {
        val sim = DriveSim(t = 1_750_000_000_000L - minutesAgo * 60_000, seed = uuid.hashCode())
        sim.drive(300, 15f).idle(20).drive(300, 15f)
        return trips.insertTrip(uuid, listOf(sim.segment()), "", null, null, emptyList(), raw = TripRaw.pieces(sim.points, emptyList()))
    }

    private suspend fun together(vararg work: suspend () -> Unit) = withTimeout(30_000) {
        val go = CompletableDeferred<Unit>()
        val all = work.map { w -> kotlinx.coroutines.CoroutineScope(Dispatchers.Default).async { go.await(); w() } }
        go.complete(Unit); all.awaitAll()
    }

    @Test fun aNoteATagThePlacesAndTheRoads_allStay() = runBlocking {
        repeat(40) { n ->
            val id = drive("t$n")
            val s = trips.segments(id).single()
            val roads = listOf(Segment(s.start, s.end, s.data.copy(roads = com.canis.hejje.domain.RoadFit(4, .9f, s.data.route))))
            together(
                { trips.setNote(id, "what the person wrote") }, { trips.setPlaces(id, "Haralur", "Hebbal") }, { trips.replaceSegments(id, roads) },
                { trips.setTag(id, "Work", true) }, { trips.recomputeAll() }, { trips.setTag(id, "Errand", true) },
            )
            val t = trips.trip(id)!!
            assertEquals("$n", "what the person wrote", t.note); assertEquals("Haralur", t.startPlace); assertEquals("Hebbal", t.endPlace)
            assertEquals(setOf("Work", "Errand"), trips.tagNames(id).toSet()); assertEquals(4, trips.segments(id).single().data.roads!!.ver)
            trips.delete(id)
        }
    }

    @Test fun cutOrDeleted_whileItIsPutOnTheRoads_itStaysSo() = runBlocking {
        repeat(30) { n ->
            val id = drive("t$n")
            val s = trips.segments(id).single()
            val roads = listOf(Segment(s.start, s.end, s.data.copy(roads = com.canis.hejje.domain.RoadFit(4, .9f, s.data.route))))
            if (n % 2 == 0) {
                together({ trips.replaceSegments(id, roads) }, { trips.delete(id) })
                assertTrue("a deleted trip does not come back", trips.all().isEmpty())
            } else {
                together({ trips.replaceSegments(id, roads) }, { trips.trim(id, s.start + 60_000, s.end) })
                val t = trips.trip(id)!!
                assertTrue("the cut is not undone", t.startTime > s.start); assertEquals(t.startTime, trips.segments(id).single().start); assertEquals(t.segmentCount, trips.segments(id).size)
                trips.delete(id)
            }
        }
    }

    @Test fun twoEditsOfOneTrip_leaveAWholeTrip() = runBlocking {
        repeat(20) { n ->
            val id = drive("t$n"); val t = trips.trip(id)!!
            val before = trips.raw(id).sumOf { it.t.size }
            val undos = ConcurrentLinkedQueue<Undo>()
            together({ trips.split(id, (t.startTime + t.endTime) / 2)?.let(undos::add) }, { trips.trim(id, t.startTime + 30_000, t.endTime)?.let(undos::add) }, { trips.setNote(id, "n") }, { trips.split(id, t.startTime + 120_000)?.let(undos::add) })
            for (x in trips.all()) { val s = trips.segments(x.id); assertEquals(x.segmentCount, s.size); assertEquals(x.startTime, s.first().start); assertEquals(x.endTime, s.last().end) }
            trips.all().sortedBy { it.startTime }.zipWithNext { a, b -> assertTrue("no minute twice", a.endTime <= b.startTime) }
            assertEquals("every fix once", before, trips.all().sumOf { x -> trips.raw(x.id).sumOf { it.t.size } })
            trips.all().forEach { trips.delete(it.id) }
        }
    }

    @Test fun aRecordingSaved_whileABackupIsWritten_andTripsAreEdited() = runBlocking {
        repeat(6) { drive("t$it", 1000L + it * 50) }
        val backup = BackupManager(app, db, trips, app.container.settings)
        val files = ConcurrentLinkedQueue<ByteArray>()
        together(
            { repeat(8) { files += java.io.ByteArrayOutputStream().also { o -> backup.writeBackup(o) }.toByteArray() } },
            { repeat(8) { drive("new$it", 500L - it * 50) } },
            { trips.all().take(6).forEach { t -> trips.trim(t.id, t.startTime + 20_000, t.endTime); trips.setNote(t.id, "edited") } },
        )
        assertEquals(14, trips.all().size)
        for (f in files) {
            val other = HejjeDb.create(app, inMemory = true)
            try { val r = BackupManager(app, other, TripRepository(other), app.container.settings).read(f.inputStream()); assertEquals("each file opens whole", 0, r.failed); assertTrue(r.added >= 6) } finally { other.close() }
        }
    }

    @Test fun twoAskForTheSameSquares_bothGetThem_andNoneIsHalf() = runBlocking {
        val dir = File(app.cacheDir, "race-tiles").apply { deleteRecursively() }
        // One layer that fills the tile.
        val body = byteArrayOf(26, -36, -89, 18) + ByteArray(299996) { (it % 251).toByte() }
        val asked = ConcurrentLinkedQueue<String>()
        val http = OkHttpClient.Builder().addInterceptor { c ->
            asked += c.request().url.encodedPath; Thread.sleep(3)
            Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(200).message("").body(if (c.request().url.encodedPath.endsWith(".pbf")) body.toResponseBody("x/y".toMediaType()) else "{\"tiles\":[\"https://tiles.test/{z}/{x}/{y}.pbf\"]}".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val tiles = RoadTiles(http, dir)
        val keys = (0..11).map { TileKey(11724 + it, 7599) }
        val hidden = listOf(Zone(TileKey.lat(7599.5), TileKey.lon(11726.5), 200.0))
        val got = ConcurrentLinkedQueue<Map<TileKey, ByteArray>>()
        together(*Array(5) { suspend { got += tiles.get(keys, hidden); Unit } })
        for (g in got) { assertNull("the private one is never asked for", g[keys[2]]); assertEquals(11, g.size); g.values.forEach { assertTrue(it.contentEquals(body)) } }
        assertTrue(asked.none { "/11726/" in it || "11726-" in it })
        assertTrue("nothing half is left behind", dir.listFiles()!!.none { it.name.endsWith(".tmp") })
        dir.deleteRecursively(); Unit
    }

    /** The app is killed at each step between saving a drive and clearing the recording it came from. */
    @Test fun killedWhileADriveIsSaved_itIsThereOnce_withAllThatWasRecorded() = runBlocking {
        val sim = DriveSim(t = 1_750_000_000_000L).drive(300, 15f).idle(20).drive(200, 15f)
        val fixes = sim.points.map { RawBuffer.toEntity("s", it) }
        class Killed : RuntimeException()
        for (at in 0..2) {
            trips.all().forEach { trips.delete(it.id) }; db.raw().deleteAll()
            db.raw().insert(fixes)
            var left = at
            // Dies before, right after, or never at the clearing.
            val dying = object : com.canis.hejje.data.db.RawDao by db.raw() {
                override suspend fun delete(session: String) { if (left == 1) throw Killed(); db.raw().delete(session); if (left == 2) { left = 0; throw Killed() } }
            }
            runCatching { com.canis.hejje.recording.TripFinalizer(app, dying, trips, app.container.settings).finalizeOrphan("s") }
            // The next start.
            val next = com.canis.hejje.recording.TripFinalizer(app, db.raw(), trips, app.container.settings)
            db.raw().sessions().forEach { next.finalizeOrphan(it) }
            assertEquals("killed at $at", 1, trips.all().size); assertEquals(1, trips.segments(trips.all().single().id).size)
            assertEquals(fixes.size, trips.raw(trips.all().single().id).sumOf { it.t.size }); assertTrue(db.raw().sessions().isEmpty())
        }
    }

    /** A drive started by hand gets its vehicle later: what the readings say of fuel is worked out for that one. */
    @Test fun anotherVehicle_theFuelIsWorkedOutAgain() = runBlocking {
        fun car(fuel: com.canis.hejje.obd.FuelType) = com.canis.hejje.obd.CarSetup(fuel, 1500, 4, 0, true, 18, 8, 1f, 0)
        val here = TripRepository(db, { id, _ -> car(when (id) { 2L -> com.canis.hejje.obd.FuelType.CNG; 3L -> com.canis.hejje.obd.FuelType.OTHER; else -> com.canis.hejje.obd.FuelType.PETROL }) }) { listOf(1L, 2L, 3L).map { com.canis.hejje.domain.Vehicle(it, "v$it") } }
        val sim = DriveSim(t = 1_750_000_000_000L).drive(600, 15f)
        val rows = sim.points.map { com.canis.hejje.data.db.ObdPointEntity(0, "", it.t, speed = 54f, rpm = 2000f, coolant = 80f, load = 40f, maf = 11f) }
        val plain = sim.segment(); val p = plain.data.profile
        fun track(f: com.canis.hejje.obd.FuelType) = com.canis.hejje.obd.ObdTrack.build(com.canis.hejje.obd.ObdRows.samples(rows), plain.start, p.stepMs, p.size, f, 1500, null)
        val id = here.insertTrip("f", listOf(com.canis.hejje.domain.Segment(plain.start, plain.end, plain.data.copy(obd = track(com.canis.hejje.obd.FuelType.PETROL)))), "", null, null, emptyList(), 1, raw = com.canis.hejje.domain.TripRaw.pieces(sim.points, rows))
        val litres = here.trip(id)!!.fuel!!
        val undo = here.setVehicle(id, 2, false)!!
        val kilos = here.segments(id).single().data.obd!!
        assertEquals("kg", kilos.fuelUnit); assertEquals(track(com.canis.hejje.obd.FuelType.CNG)!!.fuel.sum(), kilos.fuel.sum(), .01f)
        here.setVehicle(id, 3, false)
        assertNull("nothing is known of its fuel", here.trip(id)!!.fuel); assertNotNull(here.segments(id).single().data.obd!!.rpm.first())
        here.setVehicle(id, 1, false)
        assertEquals(litres, here.trip(id)!!.fuel!!, 1e-6)
        here.undo(undo); assertEquals(litres, here.trip(id)!!.fuel!!, 1e-6)
    }

    @Test fun manySettingsChangedAtOnce_allHold() = runBlocking {
        val s = app.container.settings
        repeat(20) { n ->
            s.update { it.copy(miles = false, minTripM = 0, mergeGapMin = 0) }
            together({ s.update { it.copy(miles = true) } }, { s.update { it.copy(minTripM = 100 + n) } }, { s.update { it.copy(mergeGapMin = 30) } })
            assertEquals(listOf(true, 100 + n, 30), listOf(s.current.miles, s.current.minTripM, s.current.mergeGapMin))
        }
        s.reset()
    }
}
