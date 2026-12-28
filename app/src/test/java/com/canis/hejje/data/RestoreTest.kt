package com.canis.hejje.data

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import com.canis.hejje.HejjeApp
import com.canis.hejje.data.db.HejjeDb
import com.canis.hejje.data.db.SafeDb
import com.canis.hejje.data.db.ZoneEntity
import com.canis.hejje.domain.Synthetic
import com.canis.hejje.sync.Content
import com.canis.hejje.sync.Limits
import com.canis.hejje.sync.Pack
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Restoring on a phone: into a copy, checked, and exchanged at the next start only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RestoreTest {
    private val app: HejjeApp get() = ApplicationProvider.getApplicationContext()
    private val hub = FakeGithub().apply { longList = true }
    private val open = ArrayList<Phone>()

    private inner class Phone(val name: String) {
        val context = object : ContextWrapper(app) {
            override fun getSharedPreferences(n: String, mode: Int) = app.getSharedPreferences("$name-$n", mode)
            override fun getFilesDir() = File(app.filesDir, name).apply { mkdirs() }
            override fun getNoBackupFilesDir() = File(filesDir, "apart").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?): File? = File(filesDir, "out").apply { mkdirs() }
        }
        val file: File = app.getDatabasePath("$name.db")
        var recording = false
        lateinit var db: HejjeDb
        lateinit var trips: TripRepository
        lateinit var sync: PhoneSync
        lateinit var gh: GithubBackup
        init { start(); gh.save("me/backup", wifiOnly = false, token = "t"); open += this }

        fun start() {
            db = HejjeDb.create(context, name = "$name.db")
            trips = TripRepository(db)
            val backup = BackupManager(context, db, trips, app.container.settings)
            sync = PhoneSync(context, db, trips, app.container.settings, backup, name, Limits(spare = 0), goOn = { !recording }) { Long.MAX_VALUE }
            gh = GithubBackup(context, OkHttpClient.Builder().addInterceptor(hub).build(), backup, PlainVault, "https://api.github.test", sync = sync)
        }
        fun stop() { sync.store.db.close(); db.close() }
        fun again() { stop(); start() }
        suspend fun record(n: Int, phone: Int = 0) = S.drive(n, phone).let { d -> trips.insertTrip(d.uuid, d.segments, d.note, d.from, d.to, d.tags, d.vehicle, d.passenger, raw = d.raw) }
        suspend fun all() = trips.all().associate { t -> t.uuid to listOf(t.note, t.startPlace, t.endPlace, t.vehicleId, t.passenger, trips.tagNames(t.id).sorted(), t.distanceM, Content.drive(trips.segments(t.id)), trips.raw(t.id).map(Content::raw)) }
    }

    @After fun clean() { open.forEach { p -> runCatching { p.stop() }; p.context.filesDir.deleteRecursively(); p.file.parentFile!!.listFiles()!!.filter { it.name.startsWith(p.name) }.forEach { it.delete() } } }

    @Test fun aRestore_isIdentical_andWaitsForTheNextStart() = runBlocking {
        val a = Phone("ra"); for (n in 0 until 8) a.record(n)
        a.db.zones().upsert(ZoneEntity(0, "Home", 0.1, 0.1, 200.0)); a.gh.syncBoth()
        val b = Phone("rb"); b.record(3, phone = 1); val own = b.all()
        assertEquals(8, b.gh.restoreApart())
        assertEquals("nothing here changed yet", own, b.all())
        b.again()
        assertEquals(a.all() + own, b.all()); assertEquals("Home", b.db.zones().all().single().name)
        assertTrue(File(b.file.path + SafeDb.REPLACED).exists())
        // It goes on from there: only its own drive is new.
        b.gh.syncBoth(); a.gh.syncBoth(); assertEquals(b.all(), a.all())
        val head = hub.head; b.gh.syncBoth(); a.gh.syncBoth(); assertEquals(head, hub.head)
        assertEquals("nothing missing", 0, b.gh.restoreApart())
    }

    @Test fun lostTrips_comeBack_andWhatWasRecordedMeanwhileStays() = runBlocking {
        val a = Phone("rc"); for (n in 0 until 6) a.record(n); a.gh.syncBoth()
        val before = a.all()
        a.db.openHelper.writableDatabase.execSQL("DELETE FROM trips WHERE uuid IN ('syn-4-0-1', 'syn-4-0-2')"); a.db.changes().all().forEach { a.db.changes().forget(it.uuid) }
        assertEquals(2, a.gh.restoreApart())
        // A drive is recorded before Hejje is opened anew: the copy is out of date and is not used.
        a.record(7); a.again()
        assertEquals(5, a.trips.all().size); assertTrue(a.trips.byUuid("syn-4-0-7") != null)
        assertEquals(2, a.gh.restoreApart()); a.again()
        assertEquals(before, a.all() - "syn-4-0-7"); assertEquals(7, a.trips.all().size)
    }

    @Test fun aDamagedBackup_orARecording_changesNothing() = runBlocking {
        val a = Phone("rd"); for (n in 0 until 4) a.record(n); a.gh.syncBoth()
        val b = Phone("re")
        val data = hub.files().keys.first { it.startsWith(Pack.ROOT) && "/data/" in it }
        val good = hub.bytes(data)
        hub.change(mapOf(data to good.copyOf(good.size / 2)))
        assertTrue(runCatching { b.gh.restoreApart() }.exceptionOrNull() is NotWhole)
        assertFalse(File(b.file.path + SafeDb.RESTORED).exists()); b.again(); assertEquals(0, b.trips.all().size)
        hub.change(mapOf(data to good))
        b.recording = true
        assertEquals(GithubBackup.Reason.PAUSED, (runCatching { b.gh.restoreApart() }.exceptionOrNull() as UnsafeError).reason)
        b.recording = false
        // Cut off anywhere.
        for (n in 1..6) { hub.dropAfter = n; runCatching { b.gh.restoreApart() }; hub.dropAfter = -1; assertEquals(0, b.trips.all().size) }
        assertEquals(4, b.gh.restoreApart()); b.again(); assertEquals(a.all(), b.all())
    }

    /** What 1.47 and earlier left on GitHub. */
    @Test fun aBackupInTheOldFormat_restoresTheSame() = runBlocking {
        val a = Phone("rf"); for (n in 0 until 6) a.record(n)
        a.db.zones().upsert(ZoneEntity(0, "Home", 0.1, 0.1, 200.0))
        GithubBackup(a.context, OkHttpClient.Builder().addInterceptor(hub).build(), BackupManager(a.context, a.db, a.trips, app.container.settings), PlainVault, "https://api.github.test", paceMs = 0).sync()
        assertTrue(hub.files().keys.none { it.startsWith(Pack.ROOT) })
        val b = Phone("rg")
        assertEquals(6, b.gh.restoreApart()); b.again()
        assertEquals(a.all(), b.all()); assertEquals("Home", b.db.zones().all().single().name)
    }

    /** Speeds and hard braking are told by the kind of vehicle, also in the copy a restore is made in. */
    @Test fun aRestoredTrip_isWorkedOutForItsVehicle() = runBlocking {
        val settings = app.container.settings
        settings.update { it.withVehicle(com.canis.hejje.domain.Vehicle(1, "Cycle", com.canis.hejje.domain.VehicleKind.BICYCLE)).withVehicle(com.canis.hejje.domain.Vehicle(2, "Bike", com.canis.hejje.domain.VehicleKind.MOTORBIKE)) }
        try {
            val a = Phone("rh"); for (n in 0 until 6) a.record(n); a.gh.syncBoth()
            val b = Phone("ri"); assertEquals(6, b.gh.restoreApart()); b.again()
            for (t in b.trips.all()) {
                val right = Codec.buildTrip(null, t.uuid, b.trips.segments(t.id), settings.current.vehicle(t.vehicleId), t.passenger)
                assertEquals(listOf(right.bands, right.hardBrakes, right.hardAccels, right.smoothness), listOf(t.bands, t.hardBrakes, t.hardAccels, t.smoothness))
            }
        } finally { settings.reset() }
    }

    @Test fun aTripThatCannotBeRead_comesBackFromGithub() = runBlocking {
        val a = Phone("rj"); for (n in 0 until 4) a.record(n); a.gh.syncBoth()
        val before = a.all()
        a.db.openHelper.writableDatabase.execSQL("UPDATE segments SET data = x'00' WHERE tripId = 2"); a.db.openHelper.writableDatabase.execSQL("UPDATE trip_raw SET data = x'00' WHERE tripId = 3")
        assertEquals(2, a.gh.restoreApart()); assertTrue(File(a.context.filesDir, BackupManager.DAMAGED).list()!!.size >= 2)
        a.again(); assertEquals(before, a.all())
        // And nobody is told of an edit.
        val head = hub.head; a.gh.syncBoth(); assertEquals(head, hub.head); assertEquals(0, a.gh.restoreApart())
    }

    @Test fun placesAlone_comeBackToo_andARestoreThatWasNotUsed_isSaid() = runBlocking {
        val a = Phone("rk"); a.record(0); a.db.zones().upsert(ZoneEntity(0, "Home", 0.1, 0.1, 200.0)); a.gh.syncBoth()
        val b = Phone("rl"); b.gh.syncBoth(); assertFalse(b.sync.restoreWaits)
        // Lost, and not deleted: nothing noted it, as after a damaged file was put right.
        b.db.openHelper.writableDatabase.execSQL("DELETE FROM zones"); b.sync.store.db.run("DELETE FROM marks WHERE kind = 'zone'"); b.sync.store.db.run("DELETE FROM local_ids"); b.sync.store.db.run("UPDATE fields SET seen = NULL, applied = NULL WHERE kind = 'zone'")
        assertEquals("no trip was missing", 0, b.gh.restoreApart()); assertTrue(b.sync.restoreWaits)
        b.record(5); b.again(); b.trips.all()
        assertEquals(0, b.db.zones().all().size); assertTrue(b.sync.restoreDropped); assertFalse(b.sync.restoreWaits)
        b.gh.restoreApart(); assertFalse(b.sync.restoreDropped); b.again()
        assertEquals("Home", b.db.zones().all().single().name); assertFalse(b.sync.restoreDropped); assertEquals(2, b.trips.all().size)
    }

    private companion object { val S = Synthetic(seed = 4) }
}
