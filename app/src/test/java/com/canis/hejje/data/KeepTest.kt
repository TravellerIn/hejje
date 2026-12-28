package com.canis.hejje.data

import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.canis.hejje.HejjeApp
import com.canis.hejje.data.db.HejjeDb
import com.canis.hejje.domain.BackupFile
import com.canis.hejje.domain.DriveSim
import com.canis.hejje.domain.Garage
import com.canis.hejje.domain.Gpx
import com.canis.hejje.domain.RoadFit
import com.canis.hejje.domain.Segment
import com.canis.hejje.domain.TripRaw
import com.canis.hejje.domain.Vehicle
import com.canis.hejje.domain.VehicleKind
import com.canis.hejje.sync.Content
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File

/** Nothing recorded is lost by a backup, a restore or an edit, and what could not be kept is said. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KeepTest {
    private val app: HejjeApp get() = ApplicationProvider.getApplicationContext()
    private val settings get() = app.container.settings
    private val dbs = ArrayList<HejjeDb>()
    private val dir get() = File(app.cacheDir, "folder")

    /** A phone's trips. The settings are the same for all here. */
    private inner class Phone {
        val db = HejjeDb.create(app, inMemory = true).also { dbs += it }
        val trips = TripRepository(db) { settings.current.vehicles }
        val backup = BackupManager(app, db, trips, settings)
        suspend fun drive(uuid: String, hour: Int = 0, lat: Double = 12.9, vehicle: Long? = null): Long {
            val sim = DriveSim(t = DriveSim.T0 + hour * 3_600_000L, lat, 77.6, seed = hour + 1, positionNoiseM = 3.0).drive(120, 15f).drive(8, 0f, accel = 4.5f).idle(20).drive(120, 12f)
            return trips.insertTrip(uuid, listOf(sim.segment()), "", null, null, emptyList(), vehicle, raw = TripRaw.pieces(sim.points, emptyList()))
        }
        fun damage(id: Long, table: String = "segments") = db.openHelper.writableDatabase.execSQL("UPDATE $table SET data = x'00' WHERE tripId = $id")
        suspend fun file() = ByteArrayOutputStream().also { backup.writeBackup(it) }.toByteArray()
        suspend fun toFolder(keep: Int = 1) = backup.backupInto(DocumentFile.fromFile(dir), keep, { File(it.path!!).inputStream() }) { u: Uri -> File(u.path!!).outputStream() }!!
    }

    @Before fun before() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        runBlocking { settings.reset() }
        dir.deleteRecursively(); dir.mkdirs(); File(app.filesDir, BackupManager.DAMAGED).deleteRecursively()
    }
    @After fun after() { dbs.forEach { it.close() }; runBlocking { settings.reset() } }

    private suspend fun tripsIn(f: File): Int = Phone().backup.read(f.inputStream()).let { assertEquals(0, it.failed); it.added }

    @Test fun anEmptyPhone_neverReplacesTheCopiesOfAFullOne() = runBlocking {
        val full = Phone(); repeat(3) { full.drive("t$it", it * 3) }
        // From before files had a phone's name, one of them of today.
        val old = File(dir, "hejje-backup-2026-01-01.hejje").apply { writeBytes(full.file()) }
        val today = File(dir, BackupManager.backupName()).apply { writeBytes(full.file()) }
        val other = File(dir, "hejje-backup-2020-01-01-0123abcd.hejje").apply { writeText("another phone's") }
        val (wrote, stayed) = Phone().toFolder()
        assertEquals(0, wrote.trips); assertEquals("said", 2, stayed)
        assertEquals(3, tripsIn(old)); assertEquals(3, tripsIn(today)); assertEquals("another phone's", other.readText())
        assertEquals(4, dir.list()!!.size)
    }

    @Test fun aFullCopy_takesThePlaceOfThisPhonesOlderOnes_only() = runBlocking {
        val p = Phone(); p.drive("a")
        File(dir, "hejje-backup-2026-01-01.hejje").writeBytes(p.file())
        File(dir, "hejje-backup-2020-01-01-0123abcd.hejje").writeText("another phone's")
        p.toFolder(); p.drive("b", 3)
        val (wrote, stayed) = p.toFolder()
        assertEquals(2, wrote.trips); assertEquals(0, stayed)
        val files = dir.listFiles()!!.sortedBy { it.name }
        assertEquals(2, files.size); assertEquals("another phone's", files[0].readText()); assertEquals(2, tripsIn(files[1]))
    }

    @Test fun fewerTripsThanThisMorning_theMorningsCopyStays() = runBlocking {
        val p = Phone(); val a = p.drive("a"); p.drive("b", 3)
        p.toFolder(); p.trips.delete(a)
        val (_, stayed) = p.toFolder()
        assertEquals(1, stayed); assertEquals(listOf(1, 2), dir.listFiles()!!.map { tripsIn(it) }.sorted())
    }

    @Test fun aTripThatCannotBeRead_isCounted_andNoOlderCopyGoes() = runBlocking {
        val p = Phone(); val a = p.drive("a"); p.toFolder()
        p.damage(a); p.drive("b", 3); p.drive("c", 6)
        val (wrote, stayed) = p.toFolder()
        assertEquals(2, wrote.trips); assertEquals(1, wrote.unread); assertEquals(1, stayed)
        assertEquals("the copy with it is still there", listOf(1, 2), dir.listFiles()!!.map { tripsIn(it) }.sorted())
        assertEquals(1, p.backup.writeBackup(ByteArrayOutputStream()).unread)
    }

    @Test fun aCopyThatDoesNotReadBack_replacesNothing() = runBlocking {
        val p = Phone(); p.drive("a"); p.toFolder()
        val good = dir.listFiles()!!.single().readBytes()
        val cut = runCatching {
            p.backup.backupInto(DocumentFile.fromFile(dir), 1, { u -> File(u.path!!).readBytes().let { it.copyOf(it.size / 2) }.inputStream() }) { File(it.path!!).outputStream() }
        }
        assertTrue(cut.isFailure); assertTrue(good.contentEquals(dir.listFiles()!!.single().readBytes()))
    }

    @Test fun aTripJoinedWhileTheFileIsWritten_isInItWhole() = runBlocking {
        val p = Phone(); val a = p.drive("a"); repeat(12) { p.drive("between$it", 3 + it * 3) }; val b = p.drive("b", 60)
        val whole = p.trips.segments(a) + p.trips.segments(b)
        var joined = false
        // The first one is written, and then the second is joined to it.
        var writes = 0
        p.backup.backupInto(DocumentFile.fromFile(dir), 1, { File(it.path!!).inputStream() }) { u ->
            writes++
            object : java.io.FilterOutputStream(File(u.path!!).outputStream()) {
                private var n = 0
                override fun write(b: ByteArray, off: Int, len: Int) {
                    out.write(b, off, len); n += len
                    if (n > 2_000 && !joined) { joined = true; runBlocking { assertNotNull(p.trips.merge(a, p.trips.byUuid("b")!!.id)) } }
                }
            }
        }
        assertTrue(joined); assertEquals(2, writes)
        val q = Phone(); dir.listFiles()!!.forEach { q.backup.read(it.inputStream()) }
        assertEquals(Content.drive(whole), Content.drive(q.trips.segments(q.trips.byUuid("a")!!.id)))
    }

    @Test fun anImport_leavesTheVehiclesAndSettingsHere() = runBlocking {
        val p = Phone(); p.drive("mine")
        settings.update { it.copy(miles = true).withVehicle(Vehicle(1, "Mine now", VehicleKind.MOTORBIKE)) }
        val file = BackupFile(settings = mapOf("miles" to "false", "vehicles" to Garage.encode(listOf(Vehicle(1, "As it was", VehicleKind.CAR), Vehicle(2, "Cycle", VehicleKind.BICYCLE)))))
        p.backup.restoreMeta(file)
        assertEquals(listOf("Mine now", "Cycle"), settings.current.vehicles.map { it.name }); assertTrue(settings.current.miles)
        // On a new phone all of it counts.
        settings.reset(); Phone().backup.restoreMeta(file.copy(settings = file.settings + ("theme" to "2")))
        assertEquals(listOf("As it was", "Cycle"), settings.current.vehicles.map { it.name }); assertEquals(2, settings.current.theme)
    }

    @Test fun anImport_knowsTwoCarsAtOneHour_fromOneDriveRecordedTwice() = runBlocking {
        val p = Phone(); p.drive("a")
        val q = Phone(); q.drive("same drive"); q.drive("another car", lat = 13.4)
        assertEquals(ImportResult(added = 1, duplicates = 1), p.backup.read(q.file().inputStream()))
        assertEquals(setOf("a", "another car"), p.trips.all().map { it.uuid }.toSet())
    }

    @Test fun aTripThatCannotBeRead_isPutBackFromABackup_andTheDamagedBytesAreKept() = runBlocking {
        val p = Phone(); val a = p.drive("a"); val b = p.drive("b", 3)
        val file = p.file(); val drive = Content.drive(p.trips.segments(a)); val raw = p.trips.raw(b).map(Content::raw)
        p.trips.setNote(a, "written since"); p.damage(a); p.damage(b, "trip_raw")
        assertFalse(p.trips.whole(a)); assertFalse(p.trips.whole(b))
        assertEquals(ImportResult(added = 2), p.backup.read(file.inputStream()))
        assertEquals(drive, Content.drive(p.trips.segments(a))); assertEquals(raw, p.trips.raw(b).map(Content::raw)); assertEquals("written since", p.trips.trip(a)!!.note)
        assertEquals(2, File(app.filesDir, BackupManager.DAMAGED).listFiles()!!.count { it.readBytes().contentEquals(byteArrayOf(0)) })
        // One that can be read is never replaced, also when the backup has another.
        p.trips.trim(a, p.trips.trip(a)!!.startTime + 60_000, p.trips.trip(a)!!.endTime)
        val cut = Content.drive(p.trips.segments(a))
        assertEquals(ImportResult(duplicates = 2), p.backup.read(file.inputStream())); assertEquals(cut, Content.drive(p.trips.segments(a)))
    }

    @Test fun aRoadLineWorkedOutFromBefore_doesNotUndoWhatWasWrittenMeanwhile() = runBlocking {
        val p = Phone(); val a = p.drive("a")
        var asked = 0
        val saved = p.trips.changeRoads(a) { segs ->
            // The first time, another part of the app writes the same segments with something new in them.
            if (asked++ == 0) p.trips.replaceSegments(a, segs.map { Segment(it.start, it.end, it.data.let { d -> com.canis.hejje.domain.SegmentData(d.route, d.profile, d.events, d.baro, d.obd, 7f, d.startGap, d.roads) }) })
            segs.map { Segment(it.start, it.end, it.data.copy(roads = RoadFit(4, .9f, it.data.route))) }
        }
        assertTrue(saved); assertEquals(2, asked)
        p.trips.segments(a).single().data.let { assertEquals(7f, it.lean); assertEquals(4, it.roads!!.ver) }
    }

    @Test fun oneTripThatCannotBeRead_doesNotKeepTheOthersFromBeingWorkedOutAgain() = runBlocking {
        val p = Phone(); val a = p.drive("a"); val b = p.drive("b", 3)
        val right = p.trips.trip(b)!!.bands
        p.damage(a); p.db.openHelper.writableDatabase.execSQL("UPDATE trips SET bands = '1'")
        p.trips.recomputeAll()
        assertEquals("1", p.trips.trip(a)!!.bands); assertEquals(right, p.trips.trip(b)!!.bands)
    }

    @Test fun aRecordingThatCannotBeRead_doesNotRefuseTheOneThatComes() = runBlocking {
        val p = Phone(); val a = p.drive("a"); val raw = p.trips.raw(a); val segs = p.trips.segments(a)
        p.damage(a, "trip_raw")
        p.trips.applyFromBackup("a", segs, "", null, null, emptyList(), 1, false, raw = raw)
        assertEquals(raw.map(Content::raw), p.trips.raw(a).map(Content::raw))
    }

    @Test fun takingTripsOffTheRoads_passesOverOneThatCannotBeRead() = runBlocking {
        val p = Phone(); val a = p.drive("a"); val b = p.drive("b", 3)
        p.trips.changeRoads(b) { s -> s.map { Segment(it.start, it.end, it.data.copy(roads = RoadFit(4, .9f, it.data.route))) } }
        p.damage(a)
        assertEquals(listOf(b), p.trips.onRoads()); assertFalse(p.trips.changeRoads(a) { it })
    }

    @Test fun anotherKindOfVehicle_itsTripsAreWorkedOutAgain() = runBlocking {
        settings.update { it.withVehicle(Vehicle(2, "Two", VehicleKind.CAR)) }
        val sim = DriveSim().drive(300, 6f)
        val c = app.container
        val mine = c.trips.insertTrip("in two", listOf(sim.segment()), "", null, null, emptyList(), 2)
        val before = c.trips.trip(mine)!!.bands
        c.changeVehicle(2) { it.copy(kind = VehicleKind.BICYCLE) }
        assertNotEquals(before, c.trips.trip(mine)!!.bands)
        assertEquals(Codec.buildTrip(null, "x", c.trips.segments(mine), Vehicle(2, "", VehicleKind.BICYCLE)).bands, c.trips.trip(mine)!!.bands)
        c.trips.delete(mine); Unit
    }

    @Test fun aGpxFile_hasNoVehicle_andSaysWhatItsLineIs() = runBlocking {
        val p = Phone(); val a = p.drive("a")
        assertTrue(app.getString(com.canis.hejje.R.string.gpx_recorded) in p.backup.gpx(a))
        val q = Phone(); q.backup.read(p.backup.gpx(a).toByteArray().inputStream())
        val t = q.trips.all().single()
        assertEquals(Vehicle.UNSET_ID, t.vehicleId); assertEquals("", t.note)
        p.trips.changeRoads(a) { s -> s.map { Segment(it.start, it.end, it.data.copy(roads = RoadFit(4, .9f, it.data.route))) } }
        val text = p.backup.gpx(a)
        assertTrue(app.getString(com.canis.hejje.R.string.gpx_on_roads) in text)
        assertTrue("the order GPX asks for", text.indexOf("<name>") < text.indexOf("<desc>") && text.indexOf("<desc>") < text.indexOf("<trkseg>"))
        assertEquals("Drive", Gpx.parse(text).single().name)
    }

    @Test fun aDamagedSettingsFile_isKept_andTheAppStarts() = runBlocking {
        val file = File(dir, "x.preferences_pb").apply { writeBytes(ByteArray(50) { 0x7f }) }
        val read = openSettings(app, file).data.first()
        assertTrue(read.asMap().values.any { it == app.getString(com.canis.hejje.R.string.problem_settings) })
        assertTrue(File(file.path + ".damaged").readBytes().contentEquals(ByteArray(50) { 0x7f }))
    }
}
