package com.canis.hejje.recording

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.canis.hejje.HejjeApp
import com.canis.hejje.data.RawBuffer
import com.canis.hejje.data.TripRepository
import com.canis.hejje.data.db.HejjeDb
import com.canis.hejje.domain.DriveSim
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration

/**
 * The whole automatic-recording path with simulated Bluetooth events and GPS fixes:
 * controller, crash-safe buffer, processing and storage. Only the Android service that feeds
 * real GPS fixes is left out.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RecordingFlowTest {
    private val app: HejjeApp get() = ApplicationProvider.getApplicationContext()
    private lateinit var db: HejjeDb
    private lateinit var trips: TripRepository
    private lateinit var dir: File
    private var now = DriveSim.T0
    private val grace = 25_000L

    @Before fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        db = HejjeDb.create(app, inMemory = true)
        trips = TripRepository(db)
        dir = File(app.cacheDir, "raw-flow").apply { deleteRecursively() }
        app.getSharedPreferences("recording", 0).edit().clear().commit()
        runBlocking { app.container.settings.reset() }
    }

    @After fun tearDown() = db.close()

    /** A controller as a freshly started app process would create it. */
    private fun controller(log: com.canis.hejje.data.DriveLog? = null) = RecordingController(
        app, app.container.settings, RawBuffer(dir, db.raw()), db.raw(),
        TripFinalizer(app, db.raw(), trips, app.container.settings, log, db.zones()),
        CoroutineScope(SupervisorJob() + Dispatchers.Default), clock = { now }, graceMs = grace, log = log,
    )

    private fun eventually(what: String, condition: () -> Boolean) {
        repeat(400) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(15)
        }
        throw AssertionError("Timed out waiting for: $what")
    }

    /** Feeds the simulated drive to the controller as the service would. */
    private fun RecordingController.feed(sim: DriveSim, from: Int = 0) {
        for (p in sim.points.drop(from)) {
            now = p.t
            onLocation(p)
        }
    }

    /** Changes settings and waits until the app sees the change (it is applied in the background). */
    private fun setSettings(change: (com.canis.hejje.data.SettingsData) -> com.canis.hejje.data.SettingsData) {
        val target = change(app.container.settings.current)
        runBlocking { app.container.settings.update(change) }
        eventually("settings applied") { app.container.settings.current == target }
    }

    /** Lets background database writes of the "old" process finish. */
    private fun settle() = repeat(30) {
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(10)
    }

    private fun passTime(ms: Long) {
        now += ms
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    }

    private fun tripCount() = runBlocking { trips.all().size }

    @Test fun connectDriveDisconnect_savesTrip_andParkedLocation() {
        val c = controller()
        c.carConnected()
        assertTrue(c.isRecording)
        assertNotNull(c.live.value)
        val sim = DriveSim(t = now).drive(300, 15f).drive(10, 0f, accel = 2f)
        c.feed(sim)
        assertTrue(c.live.value!!.distanceM > 4_000)
        val disconnectedAt = now
        c.carDisconnected()
        // The phone walks away from the car during the grace period; those fixes must not count.
        val walk = DriveSim(t = now, lat = sim.lat, lon = sim.lon).drive(20, 1.6f)
        c.feed(walk)
        assertTrue("still recording during the grace period", c.isRecording)
        passTime(grace)
        eventually("trip saved") { tripCount() == 1 }
        assertFalse(c.isRecording)
        assertNull(c.live.value)
        val trip = runBlocking { trips.all().single() }
        assertEquals(disconnectedAt, trip.endTime)
        assertEquals(sim.points.last().lat, trip.endLat, 1e-4)
        eventually("parked location stored") { app.container.settings.current.parkedAt == disconnectedAt }
        assertEquals(trip.endLat, app.container.settings.current.parkedLat!!, 1e-9)
        eventually("raw points discarded") { runBlocking { db.raw().sessions().isEmpty() } }
        eventually("auto-start noted for Recording health") { app.container.settings.current.lastAutoStart > 0 }
    }

    @Test fun bluetoothFlapping_keepsOneRecording() {
        val c = controller()
        c.carConnected()
        val sim = DriveSim(t = now)
        repeat(4) {
            val before = sim.points.size
            sim.drive(60, 15f)
            c.feed(sim, before)
            c.carDisconnected()
            passTime(5_000)
            sim.t = now
            c.carConnected()
            passTime(grace)
            sim.t = now
        }
        assertTrue(c.isRecording)
        assertEquals(0, tripCount())
        c.manualStop()
        eventually("one trip") { tripCount() == 1 }
        assertEquals(1, runBlocking { trips.all().single() }.segmentCount)
    }

    @Test fun reconnectWithinMergeGap_continuesSameTrip() {
        val c = controller()
        c.carConnected()
        val a = DriveSim(t = now).drive(200, 15f).drive(8, 0f, accel = 2f)
        c.feed(a)
        c.carDisconnected()
        passTime(grace)
        eventually("first trip") { tripCount() == 1 }
        passTime(20 * 60_000L)
        c.carConnected()
        val b = DriveSim(t = now, lat = a.lat, lon = a.lon).drive(200, 15f).drive(8, 0f, accel = 2f)
        c.feed(b)
        c.carDisconnected()
        passTime(grace)
        eventually("second segment") { runBlocking { trips.all().singleOrNull()?.segmentCount } == 2 }
        val trip = runBlocking { trips.all().single() }
        assertEquals(1, trip.stopCount)
        assertTrue(trip.stoppedMs > 19 * 60_000L)
    }

    @Test fun appKilledMidDrive_recordingIsRecovered_andContinues() {
        var c = controller()
        c.manualStart()
        val sim = DriveSim(t = now).drive(100, 15f)
        c.feed(sim)
        settle()
        val startedAt = c.startedAt
        // Process death: the controller is gone; a new one starts from what was saved.
        c = controller()
        assertTrue(c.isRecording)
        c.recover()
        eventually("live state restored") { c.live.value != null }
        assertEquals(startedAt, c.live.value!!.startedAt)
        eventually("distance restored from saved fixes") { c.live.value!!.distanceM > 1_000 }
        val before = sim.points.size
        sim.drive(100, 15f)
        c.feed(sim, before)
        c.manualStop()
        eventually("trip saved") { tripCount() == 1 }
        val trip = runBlocking { trips.all().single() }
        // Both halves of the drive are in the one trip.
        assertEquals(15.0 * 195, trip.distanceM, 150.0)
        assertEquals(1, trip.segmentCount)
    }

    @Test fun appKilledFarIntoADrive_goesOn_andNothingIsThrownAway() {
        var c = controller()
        c.manualStart()
        // Longer than a drive may stand still before it ends.
        val sim = DriveSim(t = now).drive(20 * 60, 15f)
        c.feed(sim); settle()
        c = controller()
        c.recover()
        eventually("live state restored") { c.live.value != null }
        val before = sim.points.size
        sim.drive(60, 15f)
        c.feed(sim, before)
        assertTrue("it was moving all along", c.isRecording)
        c.manualStop()
        eventually("trip saved") { tripCount() == 1 }
        assertEquals(15.0 * 21 * 60, runBlocking { trips.all().single() }.distanceM, 200.0)
    }

    @Test fun appKilledWhileStanding_theWaitGoesOnFromWhereItStood() {
        var c = controller()
        c.manualStart()
        val sim = DriveSim(t = now).drive(120, 15f).drive(8, 0f, accel = 2f).idle(10 * 60)
        c.feed(sim); settle()
        c = controller()
        c.recover()
        eventually("live state restored") { c.live.value != null }
        val before = sim.points.size
        sim.idle(6 * 60)
        c.feed(sim, before)
        eventually("ended by standing still, and kept") { tripCount() == 1 }
        val trip = runBlocking { trips.all().single() }
        assertTrue("it ends where it came to rest", trip.endTime - trip.startTime < 3 * 60_000)
    }

    @Test fun carComesAndGoesWhileRecoveryRuns_theDriveStillGoesOn() {
        var c = controller()
        c.carConnected()
        val sim = DriveSim(t = now).drive(100, 15f)
        c.feed(sim); settle()
        c = controller()
        c.recover()
        // The very event that woke the app, before what was saved is read.
        c.carDisconnected()
        settle()
        now += 2_000; c.carConnected()
        eventually("live state restored") { c.live.value != null }
        val before = sim.points.size
        sim.t = now
        sim.drive(100, 15f)
        c.feed(sim, before)
        c.manualStop()
        eventually("trip saved") { tripCount() == 1 }
        assertEquals(15.0 * 197, runBlocking { trips.all().single() }.distanceM, 150.0)
    }

    @Test fun clockSetBackDuringADrive_theDriveIsKept() {
        val c = controller()
        c.manualStart()
        val sim = DriveSim(t = now).drive(100, 15f)
        c.feed(sim)
        sim.t = now - 3_600_000
        val before = sim.points.size
        sim.drive(100, 15f)
        c.feed(sim, before)
        c.manualStop()
        eventually("trip saved") { tripCount() == 1 }
        val t = runBlocking { trips.all().single() }
        assertEquals("every fix is kept", sim.points.size, runBlocking { trips.raw(t.id) }.sumOf { it.t.size })
        assertTrue("${t.distanceM}", t.distanceM > 2_000)
    }

    /** Killed between Stop and the saved trip: whose drive it was, who drove and when it ended still hold. */
    @Test fun appKilledWhileSaving_theDriveKeepsItsVehicleAndDriver() {
        setSettings { it.withVehicle(com.canis.hejje.domain.Vehicle(2, "Bus")).copy(lastVehicleId = 1) }
        var c = controller()
        c.beforeFinalize = { kotlinx.coroutines.awaitCancellation() }
        c.manualStart()
        c.setTripVehicle(2); c.setTripPassenger(true)
        eventually("the vehicle used last is noted") { app.container.settings.current.lastVehicleId == 2L }
        val sim = DriveSim(t = now).drive(200, 15f)
        c.feed(sim)
        val end = now
        c.manualStop()
        c.feed(sim) // nothing of this is recorded any more
        settle()
        assertEquals("killed before it was saved", 0, tripCount())
        setSettings { it.copy(lastVehicleId = 1) }
        c = controller()
        c.recover()
        eventually("trip saved") { tripCount() == 1 }
        val t = runBlocking { trips.all().single() }
        assertEquals(2L, t.vehicleId); assertTrue(t.passenger); assertEquals(end, t.endTime)
        eventually("nothing noted is left") { app.getSharedPreferences("recording-ended", 0).all.isEmpty() }
    }

    /** With the storage full, the start must not end the app, and the drive in progress goes on. */
    @Test fun nothingCanBeWrittenAtTheStart_theDriveStillGoesOn() {
        val failed = java.util.concurrent.atomic.AtomicReference<Throwable>()
        var full = false
        val dao = object : com.canis.hejje.data.db.RawDao by db.raw() {
            override suspend fun insert(points: List<com.canis.hejje.data.db.RawPointEntity>) { if (full) throw android.database.sqlite.SQLiteFullException("full"); db.raw().insert(points) }
        }
        fun start() = RecordingController(
            app, app.container.settings, RawBuffer(dir, dao), dao, TripFinalizer(app, dao, trips, app.container.settings, null, db.zones()),
            CoroutineScope(SupervisorJob() + Dispatchers.Default + kotlinx.coroutines.CoroutineExceptionHandler { _, e -> failed.set(e) }), clock = { now }, graceMs = grace,
        )
        var c = start()
        c.manualStart()
        val sim = DriveSim(t = now).drive(100, 15f)
        c.feed(sim); settle()
        full = true
        // These are in the journal only.
        val from = sim.points.size
        sim.drive(5, 15f)
        c.feed(sim, from); settle()
        c = start()
        c.recover()
        eventually("it goes on") { c.live.value != null }
        assertNull("nothing ends the app", failed.get())
        full = false
        val before = sim.points.size
        sim.drive(100, 15f)
        c.feed(sim, before); settle()
        c.manualStop()
        eventually("trip saved") { tripCount() == 1 }
    }

    @Test fun appKilled_andCarAlreadyGone_tripEndsAtLastFix() {
        val c = controller()
        c.carConnected()
        val sim = DriveSim(t = now).drive(120, 15f)
        c.feed(sim)
        settle() // a really killed process has no saving still running in the background
        val lastFix = now
        // Killed; the car disconnects while the app is dead; the phone restarts an hour later.
        now += 3_600_000L
        val restarted = controller()
        restarted.recover()
        // The car is not connected (no Bluetooth in the test), so the drive is closed.
        eventually("trip saved") { passTime(1_000); tripCount() == 1 }
        val trip = runBlocking { trips.all().single() }
        assertEquals(lastFix, trip.endTime)
        assertFalse(restarted.isRecording)
    }

    @Test fun carConnectsWhileStartupRecoveryRuns_newRecordingIsKept() {
        // Cold start by the Bluetooth broadcast: recovery and the connect event race each other.
        val c = controller()
        c.recover()
        c.carConnected()
        val sim = DriveSim(t = now).drive(120, 15f).drive(8, 0f, accel = 2f)
        c.feed(sim)
        repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
        assertTrue("recording survived recovery", c.isRecording)
        c.carDisconnected()
        passTime(grace)
        eventually("trip saved") { tripCount() == 1 }
    }

    private val notifications get() = shadowOf(app.getSystemService(android.app.NotificationManager::class.java))
    private fun locationNotice(): String? = notifications.getNotification(com.canis.hejje.notify.Notifier.ID_LOCATION)
        ?.extras?.getString(android.app.Notification.EXTRA_TITLE)
    private fun setLocation(on: Boolean) = shadowOf(app.getSystemService(android.location.LocationManager::class.java)).setLocationEnabled(on)

    @Test fun locationOff_offersToTurnItOn_thenOffAgainAfterTheDrive() {
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        setLocation(false)
        val c = controller()
        c.carConnected()
        assertEquals("Location is off", locationNotice())
        // The user taps it and allows Location: the first fix clears the reminder.
        setLocation(true)
        val sim = DriveSim(t = now).drive(120, 15f).drive(8, 0f, accel = 2f)
        c.feed(sim)
        assertNull(locationNotice())
        c.carDisconnected()
        passTime(grace)
        eventually("trip saved") { tripCount() == 1 }
        eventually("turn-off shortcut offered") { locationNotice() == "Drive saved" }
    }

    @Test fun locationAlreadyOn_noReminders() {
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        setLocation(true)
        val c = controller()
        c.carConnected()
        assertNull(locationNotice())
        c.feed(DriveSim(t = now).drive(120, 15f))
        c.manualStop()
        eventually("trip saved") { tripCount() == 1 }
        assertNull(locationNotice())
    }

    @Test fun remindersSwitchedOff_inSettings_noReminders() {
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        setSettings { it.copy(locationPrompts = false) }
        setLocation(false)
        controller().carConnected()
        assertNull(locationNotice())
    }

    @Test fun diagnosticsLog_tellsTheStoryOfADrive() {
        val log = com.canis.hejje.data.DriveLog(db.log(), CoroutineScope(SupervisorJob() + Dispatchers.Default), clock = { now })
        val c = controller(log)
        c.carConnected(com.canis.hejje.data.DriveLog.SOURCE_COMPANION)
        passTime(6_000)
        val sim = DriveSim(t = now).drive(60, 15f)
        c.feed(sim)
        passTime(20_000) // tunnel: no fixes
        c.checkFix()
        sim.t = now
        val before = sim.points.size
        sim.drive(30, 15f).drive(8, 0f, accel = 2f)
        c.feed(sim, before)
        c.carDisconnected(source = com.canis.hejje.data.DriveLog.SOURCE_BLUETOOTH)
        passTime(grace)
        eventually("trip saved") { tripCount() == 1 }
        eventually("log complete") { runBlocking { db.log().recent(0) }.any { it.kind == "SENSORS" } }
        val entries = runBlocking { db.log().recent(0) }.sortedWith(compareBy({ it.t }, { it.id }))
        assertEquals(
            listOf("CAR_CONNECTED", "REC_STARTED", "FIRST_FIX", "GPS_LOST", "GPS_REGAINED", "CAR_DISCONNECTED", "TRIP_SAVED", "SENSORS"),
            entries.map { it.kind },
        )
        assertEquals("companion", entries[0].detail)
        assertEquals("auto", entries[1].detail)
        assertEquals("7", entries[2].detail) // first fix 7 s after the start
        assertTrue(entries[4].detail.toLong() >= 20)
        val trip = runBlocking { trips.all().single() }
        assertEquals(trip.id, entries[6].tripId)
        assertEquals("0", entries.last().detail) // simulated fixes carry no sensor data
    }

    @Test fun homeToWork_isTaggedCommute_andAPlaceTagIsAdded() {
        val sim = DriveSim(t = now)
        runBlocking {
            db.zones().upsert(com.canis.hejje.data.db.ZoneEntity(0, "Home", sim.lat, sim.lon, 200.0, icon = "home"))
        }
        val c = controller()
        c.carConnected()
        sim.drive(300, 15f).drive(8, 0f, accel = 2f)
        runBlocking {
            db.zones().upsert(com.canis.hejje.data.db.ZoneEntity(0, "Office", sim.lat, sim.lon, 200.0, icon = "work", hide = false, tag = "Work"))
        }
        c.feed(sim)
        c.carDisconnected()
        passTime(grace)
        eventually("trip saved") { tripCount() == 1 }
        val id = runBlocking { trips.all().single().id }
        eventually("auto tags") { runBlocking { trips.tagNames(id) }.toSet() == setOf("Commute", "Work") }
    }

    @Test fun autoRecordOff_ignoresTheCar() {
        setSettings { it.copy(autoRecord = false) }
        val c = controller()
        c.carConnected()
        assertFalse(c.isRecording)
        c.manualStart()
        assertTrue(c.isRecording)
    }

    @Test fun driveWithoutAnyGps_savesNothing_andReportsIt() {
        val c = controller()
        c.carConnected()
        passTime(5 * 60_000L)
        c.carDisconnected()
        passTime(grace)
        eventually("problem reported") { app.container.settings.current.lastProblem != null }
        assertEquals(0, tripCount())
        assertFalse(c.isRecording)
    }

    /** Killed on a drive, and hours later the same vehicle connects: the drive it is on now is recorded as well. */
    @Test fun carConnectsWhileAnOldDriveIsClosed_theNewDriveIsRecorded() {
        var c = controller()
        c.carConnected()
        val sim = DriveSim(t = now).drive(120, 15f)
        c.feed(sim); settle()
        now += 5 * 3_600_000L
        c = controller()
        c.recover()
        c.carConnected()
        eventually("the old drive is saved") { tripCount() == 1 }
        eventually("a new one is being recorded") { c.isRecording && c.startedAt == now }
        val next = DriveSim(t = now, lat = sim.lat, lon = sim.lon).drive(200, 15f)
        c.feed(next); settle()
        c.manualStop()
        eventually("both are saved") { tripCount() == 2 }
    }

    @Test fun carConnectedAndGoneWhileAnOldDriveIsClosed_startsNothing() {
        var c = controller()
        c.carConnected()
        c.feed(DriveSim(t = now).drive(120, 15f)); settle()
        now += 5 * 3_600_000L
        c = controller()
        c.recover()
        c.carConnected(); c.carDisconnected()
        eventually("the old drive is saved") { passTime(1_000); tripCount() == 1 }
        settle()
        assertFalse(c.isRecording)
    }

    /** Android refuses to go on after a restart: the vehicle and driver of what was recorded stay known. */
    @Test fun refusedToGoOn_theDriveKeepsItsVehicleAndDriver() {
        setSettings { it.withVehicle(com.canis.hejje.domain.Vehicle(2, "Bus")).copy(lastVehicleId = 1) }
        var c = controller()
        c.manualStart()
        c.setTripVehicle(2); c.setTripPassenger(true)
        eventually("noted") { app.container.settings.current.lastVehicleId == 2L }
        c.feed(DriveSim(t = now).drive(200, 15f)); settle()
        val end = now
        setSettings { it.copy(lastVehicleId = 1) }
        c = controller()
        c.recover()
        eventually("goes on") { (c.live.value?.lastFixAt ?: 0) > 0 }
        now += 5_000
        c.startFailed("refused")
        eventually("trip saved") { tripCount() == 1 }
        val t = runBlocking { trips.all().single() }
        assertEquals(2L, t.vehicleId); assertTrue(t.passenger); assertEquals(end, t.endTime)
    }

    private class Storage(private val real: com.canis.hejje.data.db.RawDao) : com.canis.hejje.data.db.RawDao by real {
        @Volatile var full = false
        override suspend fun insert(points: List<com.canis.hejje.data.db.RawPointEntity>) { if (full) throw android.database.sqlite.SQLiteFullException("full"); real.insert(points) }
    }

    private fun saveNotice(): String? = notifications.getNotification(com.canis.hejje.notify.Notifier.ID_SAVE)?.extras?.getString(android.app.Notification.EXTRA_TITLE)

    /** With the storage full it is said once, and the drive is saved as soon as there is room, without a restart. */
    @Test fun storageFull_isSaid_andTheDriveIsSavedLater() {
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val dao = Storage(db.raw())
        val c = RecordingController(
            app, app.container.settings, RawBuffer(dir, dao), dao, TripFinalizer(app, dao, trips, app.container.settings, null, db.zones()),
            CoroutineScope(SupervisorJob() + Dispatchers.Default), clock = { now }, graceMs = grace,
        )
        c.manualStart()
        dao.full = true
        val sim = DriveSim(t = now).drive(120, 15f)
        c.feed(sim)
        eventually("said while driving") { saveNotice() == app.getString(com.canis.hejje.R.string.notif_unwritten_title) && c.live.value!!.unwritten }
        app.getSystemService(android.app.NotificationManager::class.java).cancelAll()
        val from = sim.points.size
        sim.drive(120, 15f); c.feed(sim, from); settle()
        assertNull("once in a drive", saveNotice())
        c.manualStop()
        eventually("said at the end") { saveNotice() == app.getString(com.canis.hejje.R.string.notif_unsaved_title) }
        runBlocking { c.saveAgain() }
        assertEquals("still full", 0, tripCount())
        assertNotNull(saveNotice())
        dao.full = false
        runBlocking { c.saveAgain() }
        assertEquals(1, tripCount())
        assertEquals(240, runBlocking { trips.raw(trips.all().single().id) }.sumOf { it.t.size })
        assertNull("nothing left to say", saveNotice())
    }

    /** Positions too poor for a trip are still what was recorded. */
    @Test fun onlyPoorPositions_areKept_andSaidOnce() {
        var c = controller()
        c.manualStart()
        val sim = DriveSim(t = now).drive(200, 15f)
        for (p in sim.points) { now = p.t; c.onLocation(p.copy(acc = 120f)) }
        settle()
        c.manualStop()
        eventually("said") { app.container.settings.current.lastProblem == app.getString(com.canis.hejje.R.string.problem_weak_gps) }
        eventually("not being saved any more") { !c.finishing.value }
        assertEquals(200, runBlocking { db.raw().points(db.raw().sessions().single()) }.size)
        setSettings { it.copy(lastProblem = null) }
        c = controller()
        c.recover(); settle()
        runBlocking { c.saveAgain() }
        assertEquals(200, runBlocking { db.raw().points(db.raw().sessions().single()) }.size)
        assertNull("not said again at every start", app.container.settings.current.lastProblem)
    }

    /** The phone's clock is put right during a drive: its order, length and end follow the time that passed. */
    @Test fun clockSetDuringADrive_changesNothing() {
        var passed = 1_000_000L
        val clock = DriveClock({ now }, { passed })
        val c = RecordingController(
            app, app.container.settings, RawBuffer(dir, db.raw()), db.raw(), TripFinalizer(app, db.raw(), trips, app.container.settings, null, db.zones()),
            CoroutineScope(SupervisorJob() + Dispatchers.Default), clock = clock::now, graceMs = grace, driveClock = clock,
        )
        c.manualStart()
        val began = now
        val sim = DriveSim(t = now).drive(600, 15f)
        // As the service does it: each position gets the drive's own time.
        sim.points.forEachIndexed { i, p ->
            now += 1_000; passed += 1_000
            if (i == 200) now -= 5 * 60_000
            if (i == 400) now += 60 * 60_000
            c.onLocation(p.copy(t = c.time()))
        }
        c.manualStop()
        eventually("trip saved") { tripCount() == 1 }
        val t = runBlocking { trips.all().single() }
        assertEquals(began + 600_000, t.endTime)
        assertEquals(15.0 * 595, t.distanceM, 100.0)
        assertEquals("between drives it is the phone's clock again", now, c.time())
        clock.resume(now + 60_000)
        assertEquals("never before what is stored", now + 60_001, c.time())
    }

    /** Killed just after the state says the drive is over: it is saved, with its own end. */
    @Test fun appKilledAsTheDriveEnds_itIsSaved() {
        var c = controller()
        c.manualStart()
        c.feed(DriveSim(t = now).drive(200, 15f)); settle()
        app.getSharedPreferences("recording", 0).edit().putBoolean("recording", false).commit()
        c = controller()
        c.recover()
        eventually("trip saved") { tripCount() == 1 }
    }

    /** GPS lost ten minutes before the end: the parked place is an old one, and known to be. */
    @Test fun gpsLostBeforeTheEnd_theParkedPlaceSaysSo() {
        val c = controller()
        c.carConnected()
        c.feed(DriveSim(t = now).drive(200, 15f))
        val last = now
        now += 10 * 60_000
        c.manualStop()
        eventually("parked") { app.container.settings.current.parkedAt == now }
        eventually("said to be old") { ParkedFix.of(app, now) == last }
        ParkedFix.note(app, now + 1, now - 30_000)
        assertNull(ParkedFix.of(app, now + 1))
    }

    @Test fun recovering_leavesTheDriveThatJustBeganAlone() = runBlocking {
        val sim = DriveSim(t = now).drive(40, 15f)
        RawBuffer(dir, db.raw()).also { b -> sim.points.take(20).forEach { b.append("old", it) } }
        val b = RawBuffer(dir, db.raw())
        sim.points.drop(20).take(10).forEach { b.append("new", it) }
        b.recover()
        assertEquals(20, db.raw().points("old").size)
        assertEquals("still in hand", 10, b.pendingCount)
        assertEquals("not read by another", 0, db.raw().points("new").size)
        sim.points.drop(30).forEach { b.append("new", it) }
        b.flush()
        assertEquals(20, db.raw().points("new").size)
    }

    @Test fun heightsOfTwoKinds_areNeverMixed_andOldPositionsAreLeftOut() {
        val sea = Fixes()
        assertEquals(920f, sea.height(920f, 834f), 0f)
        assertTrue(sea.height(null, 834f).isNaN())
        val ellipsoid = Fixes()
        assertTrue(ellipsoid.height(null, null).isNaN())
        assertEquals(834f, ellipsoid.height(null, 834f), 0f)
        assertEquals(835f, ellipsoid.height(921f, 835f), 0f)
        assertTrue(Fixes.fresh(9_000, 0)); assertFalse("from before the drive", Fixes.fresh(11_000, 2_000))
        assertTrue("late, but measured during the drive", Fixes.fresh(40_000, 60_000))
    }

    @Test fun pausedByHand_isParked_notStandingStill() {
        val c = controller()
        c.manualStart()
        assertTrue(c.live.value!!.canPause)
        val sim = DriveSim(t = now).drive(300, 15f).drive(20, 0f, accel = 3f)
        c.feed(sim)
        c.pause()
        val pausedAt = now
        assertTrue(c.live.value!!.paused)
        val shown = c.live.value!!.driveMs(now)
        var n = sim.points.size
        sim.drive(40 * 60, 0f); c.feed(sim, n)
        assertTrue("standing on purpose does not end it", c.isRecording)
        assertEquals("the time stands still", shown, c.live.value!!.driveMs(now))
        c.resumeDrive()
        val resumedAt = now
        n = sim.points.size
        sim.drive(300, 15f).drive(20, 0f, accel = 3f); c.feed(sim, n)
        val end = now
        c.manualStop()
        eventually("saved as one trip") { tripCount() == 1 }
        val t = runBlocking { trips.all().single() }
        assertEquals(2, t.segmentCount)
        assertEquals(resumedAt - pausedAt, t.stoppedMs)
        assertEquals(end - DriveSim.T0 - (resumedAt - pausedAt), t.driveMs)
        val fixes = runBlocking { trips.raw(t.id) }.sumOf { it.fixes().size }
        assertEquals("everything recorded stays", sim.points.size, fixes)
        eventually("nothing left behind") { app.getSharedPreferences("recording-ended", 0).all.isEmpty() }
    }

    @Test fun forgottenResume_losesNothing_alsoWhenTheAppWasKilled() {
        val c = controller()
        c.manualStart()
        val sim = DriveSim(t = now).drive(300, 15f).drive(20, 0f, accel = 3f)
        c.feed(sim)
        c.pause()
        var n = sim.points.size
        sim.drive(300, 0f); c.feed(sim, n)
        settle()
        val again = controller()
        again.recover()
        eventually("still paused after a restart") { again.live.value?.paused == true }
        val before = again.live.value!!.distanceM
        n = sim.points.size
        sim.drive(300, 15f); again.feed(sim, n)
        assertFalse("it goes on by itself", again.live.value!!.paused)
        assertTrue(again.live.value!!.distanceM - before > 4_000)
        again.manualStop()
        eventually("saved") { tripCount() == 1 }
        val t = runBlocking { trips.all().single() }
        assertEquals(2, t.segmentCount)
        assertEquals(300_000.0, t.stoppedMs.toDouble(), 10_000.0)
        assertTrue("both ways are there: ${t.distanceM}", t.distanceM > 8_000)
    }

    @Test fun stoppedWhilePaused_endsWhereThePauseBegan_andBluetoothHasNoPause() {
        val c = controller()
        c.manualStart()
        val sim = DriveSim(t = now).drive(300, 15f).drive(20, 0f, accel = 3f)
        c.feed(sim)
        c.pause()
        val pausedAt = now
        val n = sim.points.size
        sim.drive(600, 0f); c.feed(sim, n)
        c.manualStop()
        eventually("saved") { tripCount() == 1 }
        val t = runBlocking { trips.all().single() }
        assertEquals(pausedAt, t.endTime)
        assertEquals(1, t.segmentCount)
        now += 3 * 3_600_000L
        c.carConnected()
        c.pause()
        assertFalse("the vehicle tells by itself", c.live.value!!.paused || c.live.value!!.canPause)
    }
}
