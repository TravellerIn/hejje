package com.canis.hejje.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.canis.hejje.HejjeApp
import com.canis.hejje.data.db.HejjeDb
import com.canis.hejje.data.db.SafeDb
import com.canis.hejje.data.db.UpgradeStop
import com.canis.hejje.domain.DriveSim
import com.canis.hejje.domain.TripRaw
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.RandomAccessFile

/** What the database page says must be true: also of a broken one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DbHealthTest {
    private val app: HejjeApp get() = ApplicationProvider.getApplicationContext()
    private val name = "health.db"
    private val file get() = app.getDatabasePath(name)
    private var db = open()
    private fun open() = HejjeDb.create(ApplicationProvider.getApplicationContext<Context>(), name = name)
    private fun health() = DbHealth(db, TripRepository(db), { 5L }) { it == "t2" }

    @After fun close() { db.close(); file.parentFile!!.listFiles()!!.filter { it.name.startsWith("health") }.forEach { it.delete() } }

    private suspend fun fill(n: Int = 6) = (1..n).map { i ->
        val sim = DriveSim(t = 1_750_000_000_000L + i * 7_200_000L, seed = i).drive(200, 15f)
        TripRepository(db).insertTrip("t$i", listOf(sim.segment()), "", null, null, emptyList(), raw = if (i % 2 == 0) TripRaw.pieces(sim.points, emptyList()) else emptyList())
    }
    private fun sql(s: String) = db.openHelper.writableDatabase.execSQL(s)

    @Test fun aHealthyOne_isFine_andNothingIsChanged() = runBlocking {
        fill()
        fun all() = db.openHelper.readableDatabase.query("SELECT group_concat(hex(data)) FROM segments").use { it.moveToFirst(); it.getString(0) }
        val before = all()
        val seen = ArrayList<Int>()
        val r = health().check { i, _ -> seen += i }
        assertNull(r.damage); assertEquals(6, r.trips); assertTrue(r.badTrips.isEmpty()); assertEquals(3, r.withRecording); assertEquals("said, but no fault", 3, r.withoutRecording)
        assertEquals(0, r.attention); assertEquals(5L, r.upgradedAt); assertEquals((0..5).toList(), seen); assertEquals(before, all())
    }

    @Test fun nothingInIt_isNoFault() = runBlocking { health().check().let { assertEquals(0, it.trips); assertEquals(0, it.attention) } }

    @Test fun aTripThatCannotBeRead_isNamed_andTheOthersCounted() = runBlocking {
        val ids = fill()
        sql("UPDATE segments SET data = x'0102' WHERE tripId = ${ids[1]}") // t2, which GitHub has
        sql("DELETE FROM segments WHERE tripId = ${ids[2]}")
        sql("UPDATE trip_raw SET data = x'00' WHERE tripId = ${ids[3]}")
        val r = health().check()
        assertEquals(listOf(ids[1], ids[2]), r.badTrips.map { it.id }.sorted()); assertEquals(1, r.badTrips.count { it.onGithub })
        assertEquals(listOf(ids[3]), r.badRecordings.map { it.id }); assertEquals(6, r.trips); assertEquals(2, r.attention)
    }

    @Test fun rowsWithoutTheirTrip_areTold() = runBlocking {
        fill()
        db.close()
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL("PRAGMA foreign_keys = OFF"); it.execSQL("UPDATE segments SET tripId = 999 WHERE tripId = 1") }
        db = open()
        val r = health().check()
        assertEquals(1, r.loose); assertEquals("and that trip has no drive", 1, r.badTrips.size)
    }

    @Test fun aDamagedFile_isSaid_andNeverCrashes() = runBlocking {
        fill(40)
        db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
        db.close()
        RandomAccessFile(file, "rw").use { f -> f.seek(f.length() * 6 / 10 / 4096 * 4096); f.write(ByteArray(4096 * 3) { 0x5A }) }
        val size = file.length()
        db = open()
        val r = health().check()
        assertNotNull(r.damage); assertTrue(r.attention > 0)
        assertEquals("Android would have deleted all of it", size, file.length())
        assertTrue("the others are still read: ${r.trips!! - r.badTrips.size}", r.trips!! - r.badTrips.size > 0)
        db.close(); db = open()
        assertEquals("and at the next start", r.trips, health().check().trips)
    }

    /** Not even the list of tables can be read. */
    @Test fun oneThatCannotBeOpened_staysWhereItIs_andTheNextStartSaysSo() = runBlocking {
        fill(3)
        db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
        db.close()
        RandomAccessFile(file, "rw").use { f -> f.seek(100); f.write(ByteArray(3000) { 0x5A }) }
        val bytes = file.readBytes()
        db = open()
        assertTrue(runCatching { db.openHelper.writableDatabase }.exceptionOrNull() is UpgradeStop)
        assertTrue(bytes.contentEquals(file.readBytes()))
        assertEquals(SafeDb.Problem.DAMAGED, SafeDb.problem(app, name))
        SafeDb.again(app, name); assertNull(SafeDb.problem(app, name))
    }
}
