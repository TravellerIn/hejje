package com.canis.hejje.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.canis.hejje.HejjeApp
import com.canis.hejje.data.db.HejjeDb
import com.canis.hejje.data.db.TripExtraEntity
import com.canis.hejje.domain.DriveSim
import com.canis.hejje.domain.Extras
import com.canis.hejje.ui.detail.GroundState
import com.canis.hejje.domain.LandCover
import com.canis.hejje.domain.Saved
import com.canis.hejje.domain.SavedWild
import com.canis.hejje.domain.TripRaw
import com.canis.hejje.replay.Weather
import com.canis.hejje.sync.Content
import com.canis.hejje.work.ExtrasWorker
import com.canis.hejje.work.ExtrasWorker.Which
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/** What is kept with a trip beyond its recording: looked up once, never lost, never in the way of the recording. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ExtrasTest {
    private val app: HejjeApp get() = ApplicationProvider.getApplicationContext()
    private val db = HejjeDb.create(ApplicationProvider.getApplicationContext<Context>(), inMemory = true)
    private val trips = TripRepository(db)
    private val store = ExtrasStore(db)
    private val backup = BackupManager(app, db, trips, app.container.settings)

    @After fun close() = db.close()

    private suspend fun drive(uuid: String, minutesAgo: Long, into: TripRepository = trips): Long {
        val sim = DriveSim(t = T0 - minutesAgo * 60_000, seed = uuid.hashCode())
        sim.drive(400, 15f).idle(20).drive(400, 15f)
        return into.insertTrip(uuid, listOf(sim.segment()), "", null, null, emptyList(), raw = TripRaw.pieces(sim.points, emptyList()))
    }

    /** Something of [kind] for all of trip [id], told apart by [mark]. */
    private suspend fun made(id: Long, kind: String, mark: String = "m", from: TripRepository = trips): Saved {
        val t = from.trip(id)!!
        val mid = (t.startTime + t.endTime) / 2
        val body = when (kind) {
            Extras.ROAD, Extras.LAND -> ExtraForm.spansJson(listOf(Extras.Span(t.startTime, mid, if (kind == Extras.ROAD) Extras.CITY else "First $mark", 1000.0), Extras.Span(mid, t.endTime, if (kind == Extras.ROAD) Extras.HIGHWAY else "Second $mark", 3000.0)))
            Extras.WEATHER -> ExtraForm.hoursJson(listOf(Weather.Hour(t.startTime / 1000, 40.0, 0.5, 9000.0, 61)))
            Extras.GROUND -> ExtraForm.cutsJson(emptyList())
            else -> ExtraForm.wildJson(SavedWild(6, listOf(SavedWild.Place(listOf(t.startTime, t.startTime + 60_000), listOf(1.0, 1.01), listOf(2.0, 2.01), 1.2, "FOREST", "Bandipur"))))
        }
        return Saved(kind, Extras.DONE, "test $mark", T0, Extras.VERSION, t.startTime, t.endTime, 0, body)
    }
    private suspend fun fill(id: Long, mark: String = "m") { for (k in Extras.KINDS) trips.trip(id)!!.let { t -> assertTrue(store.put(id, t.startTime, t.endTime, made(id, k, mark))) } }
    private suspend fun recorded(id: Long) = Content.drive(trips.segments(id)) to trips.raw(id).map(Content::raw)

    @Test fun everyTripThatComesIn_waitsForEachKind_andOnlyOnce() = runBlocking {
        val id = drive("a", 100)
        assertEquals(Extras.KINDS.toSet(), db.extras().of(id).map { it.kind }.toSet())
        assertTrue(db.extras().of(id).all { it.state == Extras.WAITING && it.body == null })
        assertTrue("not looked up is not the same as nothing found", store.observe(id).first().isEmpty())
        trips.setNote(id, "note"); trips.setVehicle(id, 1, false)
        assertEquals(Extras.KINDS.size, db.extras().of(id).size)
    }

    @Test fun theDatabaseAndKotlin_agreeOnWhatWaits() = runBlocking {
        val id = drive("a", 100)
        val t = trips.trip(id)!!
        val r = Random(3)
        repeat(400) { n ->
            val s = Saved(
                Extras.KINDS[r.nextInt(5)], r.nextInt(4), "", 0, r.nextInt(Extras.VERSION + 1), t.startTime + r.nextLong(-1, 2), t.endTime + r.nextLong(-1, 2), listOf(0L, 5L, 10L, 15L)[r.nextInt(4)],
            )
            db.extras().put(TripExtraEntity(0, id, s.kind, s.state, "", 0, s.version, s.from, s.to, s.again))
            assertEquals("$n $s", s.due(t.startTime, t.endTime, 10), store.due(listOf(s.kind), now = 10).isNotEmpty())
        }
    }

    @Test fun trimmed_itKeepsWhatIsKnown_ofThePartThatIsLeft() = runBlocking {
        val id = drive("a", 100); fill(id)
        val before = trips.trip(id)!!
        val undo = trips.trim(id, before.startTime + 60_000, before.endTime - 60_000)!!
        val after = trips.trip(id)!!
        assertTrue(after.startTime > before.startTime && after.endTime < before.endTime)
        val known = store.observe(id).first()
        val road = known.held(Extras.ROAD, after.startTime, after.endTime, ExtraForm::spans)!!
        assertEquals(after.startTime, Extras.clip(road, after.startTime, after.endTime).first().from)
        assertNotNull(known.held(Extras.WEATHER, after.startTime, after.endTime, ExtraForm::hours))
        assertNull("measured kilometres do not fit any more", known.held(Extras.WILD, after.startTime, after.endTime, ExtraForm::wild))
        assertEquals("only that is looked up again", listOf(Extras.WILD), store.due(Extras.KINDS, now = T0).map { it.kind })
        assertNotNull("and it is still there until then", db.extras().one(id, Extras.WILD)!!.body)
        trips.undo(undo)
        assertTrue(store.due(Extras.KINDS, now = T0).isEmpty())
    }

    @Test fun split_bothPartsKnowTheirOwn_joined_theyKnowItTogether_undoneItIsAsBefore() = runBlocking {
        val id = drive("a", 100); fill(id)
        val t = trips.trip(id)!!
        val before = store.of(id).sortedBy { it.kind }
        val recorded = recorded(id)
        val undo = trips.split(id, (t.startTime + t.endTime) / 2)!!
        val both = trips.all().sortedBy { it.startTime }
        assertEquals(2, both.size)
        for (x in both) {
            val roads = store.observe(x.id).first().held(Extras.ROAD, x.startTime, x.endTime, ExtraForm::spans)!!.let { Extras.clip(it, x.startTime, x.endTime) }
            assertTrue(roads.isNotEmpty() && roads.all { it.from >= x.startTime && it.to <= x.endTime })
        }
        trips.undo(undo)
        assertEquals(before, store.of(trips.all().single().id).sortedBy { it.kind }); assertEquals(recorded, recorded(trips.all().single().id))

        val b = drive("b", 60); fill(b, "b")
        val joined = trips.merge(id.let { trips.byUuid("a")!!.id }, b)!!
        val one = trips.all().single()
        val land = store.observe(one.id).first().held(Extras.LAND, one.startTime, one.endTime, ExtraForm::spans)!!
        assertEquals(listOf("First m", "Second m", "First b", "Second b"), land.map { it.v })
        assertEquals(2, store.observe(one.id).first().held(Extras.WEATHER, one.startTime, one.endTime, ExtraForm::hours)!!.size)
        assertEquals("looked up again, and there until then", setOf(Extras.WILD, Extras.GROUND), store.due(Extras.KINDS, now = T0).map { it.kind }.toSet())
        assertEquals(2, ExtraForm.wild(store.of(one.id).first { it.kind == Extras.WILD }.body)!!.places.size)
        trips.undo(joined)
        assertEquals(2, trips.all().size); assertTrue(store.due(Extras.KINDS, now = T0).isEmpty()); assertEquals(recorded, recorded(trips.byUuid("a")!!.id))
    }

    @Test fun joinedWithOneThatStillWaits_nothingKnownIsLost_andTheWholeIsLookedUp() = runBlocking {
        val a = drive("a", 100); val b = drive("b", 60)
        fill(b, "b")
        trips.merge(a, b)
        val one = trips.all().single()
        assertEquals(Extras.KINDS.size, store.of(one.id).count { it.state == Extras.DONE })
        assertNull("half of it is not the whole", store.observe(one.id).first().held(Extras.ROAD, one.startTime, one.endTime, ExtraForm::spans))
        assertEquals(Extras.KINDS.toSet(), store.due(Extras.KINDS, now = T0).map { it.kind }.toSet())
    }

    private suspend fun road(id: Long) = trips.trip(id)!!.let { t -> ExtraForm.spans(store.of(id).first { it.kind == Extras.ROAD }.body).let { Extras.sums(Extras.clip(it, t.startTime, t.endTime)) } }

    @Test fun splitAndJoinedAgain_nothingIsCountedTwice() = runBlocking {
        val id = drive("a", 100); fill(id)
        val t = trips.trip(id)!!
        trips.split(id, t.startTime + (t.endTime - t.startTime) / 4)
        val (a, b) = trips.all().sortedBy { it.startTime }
        trips.merge(a.id, b.id)
        val one = trips.all().single()
        assertEquals(1000.0, road(one.id).getValue(Extras.CITY), 1.0); assertEquals(3000.0, road(one.id).getValue(Extras.HIGHWAY), 1.0)
        assertEquals(1000.0, store.sums(mapOf(one.id to (one.startTime to one.endTime))).roads.getValue(Extras.CITY), 1.0)
        assertEquals("shown at once", 2, Extras.crossed(ExtraForm.spans(store.observe(one.id).first().getValue(Extras.LAND).body)).size)
        assertEquals(1, ExtraForm.wild(store.of(one.id).first { it.kind == Extras.WILD }.body)!!.places.size)
    }

    @Test fun trimmedThenJoined_whatWasCutAwayStaysAway() = runBlocking {
        val a = drive("a", 100); val b = drive("b", 60); fill(a); fill(b, "b")
        val t = trips.trip(a)!!
        trips.trim(a, t.startTime, (t.startTime + t.endTime) / 2 - 5_000)
        trips.merge(a, b)
        val r = road(trips.all().single().id)
        assertEquals("only the second's", 3000.0, r.getValue(Extras.HIGHWAY), 1.0)
    }

    @Test fun joinedOnceMore_aGapIsStillLookedUp() = runBlocking {
        val a = drive("a", 150); val b = drive("b", 100); val c = drive("c", 50); fill(a); fill(c, "c")
        trips.merge(a, b)
        trips.merge(a, c)
        val one = trips.all().single()
        assertEquals(Extras.KINDS.toSet(), store.due(Extras.KINDS, now = T0).map { it.kind }.toSet())
        assertEquals("what is known is still there", 2000.0, road(one.id).getValue(Extras.CITY), 1.0)
        val shown = GroundState.of(store.observe(one.id).first(), one.startTime, one.endTime, 10_000.0)
        assertEquals(2000.0, shown.roads.getValue(Extras.CITY), 1.0); assertEquals("the rest is said to be unknown", 2000.0, shown.roads.getValue(Extras.UNKNOWN), 1.0)
        assertTrue("where they lie is not known", shown.lands.isEmpty())
        assertEquals("not among the known ones", 0, store.sums(mapOf(one.id to (one.startTime to one.endTime))).known)
        // The one that was trimmed covers more than itself, and still not the other.
        val d = drive("d", 40); val e = drive("e", 20); fill(d)
        val t = trips.trip(d)!!
        db.extras().put(db.extras().one(d, Extras.ROAD)!!.of(d, toTime = t.endTime + 3_600_000))
        trips.merge(d, e)
        assertTrue(store.due(listOf(Extras.ROAD), now = T0).any { it.tripId == d })
    }

    @Test fun joined_whatIsNotFinalYet_isLookedAtAgain_andNothingFoundIsStillAWay() = runBlocking {
        val a = drive("a", 100); val b = drive("b", 60)
        val ta = trips.trip(a)!!; val tb = trips.trip(b)!!
        store.put(a, ta.startTime, ta.endTime, made(a, Extras.WEATHER)); store.put(b, tb.startTime, tb.endTime, made(b, Extras.WEATHER).copy(again = T0 + 5))
        store.put(a, ta.startTime, ta.endTime, Saved(Extras.LAND, Extras.NOTHING, "", T0, Extras.VERSION, ta.startTime, ta.endTime)); store.put(b, tb.startTime, tb.endTime, made(b, Extras.LAND))
        trips.merge(a, b)
        assertEquals(T0 + 5, db.extras().one(a, Extras.WEATHER)!!.again)
        assertEquals("after the first drive", ta.distanceM, Extras.crossed(ExtraForm.spans(store.observe(a).first().getValue(Extras.LAND).body)).first().fromM, 1.0)
    }

    @Test fun nothing_neverTakesThePlaceOfWhatWasFound() = runBlocking {
        val id = drive("a", 100); val t = trips.trip(id)!!
        val forecast = made(id, Extras.WEATHER).copy(again = T0 - 1)
        store.put(id, t.startTime, t.endTime, forecast)
        val none = Saved(Extras.WEATHER, Extras.NOTHING, "test", T0, Extras.VERSION, t.startTime, t.endTime)
        assertEquals(1, store.due(listOf(Extras.WEATHER), now = T0).size)
        ExtrasWorker.run(store, Which.OLD, 0, listOf(Extras.WEATHER), { false }, { T0 }) { none }
        assertEquals(forecast.body, store.of(id).single().body)
        assertTrue("and it is not asked again and again", store.due(listOf(Extras.WEATHER), now = Long.MAX_VALUE).isEmpty())
        store.put(id, t.startTime, t.endTime, forecast)
        assertFalse("nor from another device", store.take(id, listOf(none)))
        assertEquals(Extras.DONE, store.of(id).single().state)
    }

    @Test fun aResultForATripThatChangedMeanwhile_isDropped() = runBlocking {
        val id = drive("a", 100)
        val old = trips.trip(id)!!
        val late = made(id, Extras.ROAD)
        trips.trim(id, old.startTime + 60_000, old.endTime)
        assertFalse(store.put(id, old.startTime, old.endTime, late))
        assertEquals(Extras.WAITING, db.extras().one(id, Extras.ROAD)!!.state)
        trips.delete(id)
        assertFalse(store.put(id, old.startTime, old.endTime, late)); assertTrue(db.extras().of(id).isEmpty())
    }

    @Test fun aSavedResult_isNeverReplacedByAFailure() = runBlocking {
        val id = drive("a", 100); fill(id)
        val t = trips.trip(id)!!
        val before = store.of(id)
        db.extras().redoWild("test m"); assertEquals(1, store.due(Extras.KINDS, now = T0).size)
        for (failure in listOf<Exception>(IOException("no network"), IllegalStateException("broken"))) {
            val out = ExtrasWorker.run(store, Which.OLD, 0, Extras.KINDS, { false }, { T0 }) { throw failure }
            assertEquals(0, out.saved)
            assertEquals(before.map { it.body }.toSet(), store.of(id).map { it.body }.toSet())
        }
        assertFalse(store.put(id, t.startTime, t.endTime, Saved(Extras.ROAD, Extras.UNREADABLE, version = Extras.VERSION, from = t.startTime, to = t.endTime)))
    }

    @Test fun theNewestFirst_whatIsDoneStaysDone_andAFailureKeepsOthersFromWaiting() = runBlocking {
        val ids = (1..6).map { drive("t$it", it * 100L) } // t1 is the newest
        val asked = ArrayList<Long>()
        // One trip's square cannot be had, the others go on.
        val first = ExtrasWorker.run(store, Which.OLD, 0, listOf(Extras.ROAD), { false }, { T0 }) { d -> asked += d.tripId; if (d.tripId == ids[1]) throw IOException("503") else made(d.tripId, d.kind) }
        assertEquals(ids, asked); assertEquals(5, first.saved); assertFalse("tried again later", first.all)
        asked.clear()
        // Killed after that and started anew: only what is left.
        val second = ExtrasWorker.run(ExtrasStore(db), Which.OLD, 0, listOf(Extras.ROAD), { false }, { T0 }) { d -> asked += d.tripId; made(d.tripId, d.kind) }
        assertEquals(listOf(ids[1]), asked); assertTrue(second.all)
        assertTrue(ExtrasWorker.run(store, Which.OLD, 0, listOf(Extras.ROAD), { false }, { T0 }) { error("nothing is left") }.all)
    }

    @Test fun withoutInternet_itSoonGivesUp_andTriesLater() = runBlocking {
        (1..20).forEach { drive("t$it", it * 100L) }
        val n = AtomicInteger()
        val out = ExtrasWorker.run(store, Which.OLD, 0, Extras.KINDS, { false }, { T0 }) { n.incrementAndGet(); throw IOException("offline") }
        assertFalse(out.all); assertEquals(4, n.get()); assertEquals(100, store.due(Extras.KINDS, now = T0).size)
    }

    @Test fun theMomentADriveStarts_itStops() = runBlocking {
        (1..3).forEach { drive("t$it", it * 100L) }
        var driving = false
        var cancelled = false
        val began = System.currentTimeMillis()
        launch(Dispatchers.Default) { delay(300); driving = true }
        val out = ExtrasWorker.run(store, Which.OLD, 0, Extras.KINDS, { driving }, { T0 }) { try { delay(60_000); null } catch (e: kotlinx.coroutines.CancellationException) { cancelled = true; throw e } }
        assertTrue("within two seconds", System.currentTimeMillis() - began < 5_000); assertTrue(cancelled); assertFalse(out.all); assertEquals(0, out.saved)
        val n = AtomicInteger()
        ExtrasWorker.run(store, Which.OLD, 0, Extras.KINDS, { true }, { T0 }) { n.incrementAndGet(); null }
        assertEquals("nothing begins during one", 0, n.get())
    }

    @Test fun severalAtOnce_doNothingTwice_andATripBeingLookedAtDoesNotWaitForAll() = runBlocking {
        val ids = (1..8).map { drive("t$it", it * 100L) }
        val done = java.util.Collections.synchronizedList(ArrayList<Pair<Long, String>>())
        suspend fun go(which: Which, trip: Long = 0) = ExtrasWorker.run(store, which, trip, Extras.KINDS, { false }, { T0 }) { d -> delay(15); done += d.tripId to d.kind; made(d.tripId, d.kind) }
        val all = listOf(async(Dispatchers.Default) { go(Which.OLD) }, async(Dispatchers.Default) { go(Which.NEW) }, async(Dispatchers.Default) { go(Which.HERE) })
        delay(60)
        go(Which.ONE, ids.last())
        assertTrue("before the oldest had its turn", done.size < 40)
        assertTrue(store.due(Extras.KINDS, now = T0).none { it.tripId == ids.last() })
        all.awaitAll()
        assertEquals(40, done.size); assertEquals(40, done.toSet().size); assertTrue(store.due(Extras.KINDS, now = T0).isEmpty())
    }

    @Test fun editsWhileItWorks_neverLeaveAWrongResult_norTouchTheRecording() = runBlocking {
        val ids = (1..6).map { drive("t$it", it * 100L) }
        val before = ids.associateWith { recorded(it) }
        val r = Random(5)
        val work = async(Dispatchers.Default) { repeat(6) { ExtrasWorker.run(store, Which.OLD, 0, Extras.KINDS, { false }, { T0 }) { d -> val m = made(d.tripId, d.kind); delay(r.nextLong(4)); m } } }
        val undos = ArrayList<Undo>()
        repeat(30) {
            val id = (trips.all().randomOrNull(r) ?: return@repeat).id; val t = trips.trip(id)!!
            when (r.nextInt(4)) {
                0 -> trips.trim(id, t.startTime + 5_000, t.endTime - 5_000)?.let(undos::add)
                1 -> trips.split(id, (t.startTime + t.endTime) / 2)?.let(undos::add)
                2 -> trips.delete(id)?.let(undos::add)
                else -> trips.setNote(id, "note $it")
            }
            delay(3)
        }
        undos.asReversed().forEach { trips.undo(it) }
        work.await()
        ExtrasWorker.run(store, Which.OLD, 0, Extras.KINDS, { false }, { T0 }) { d -> made(d.tripId, d.kind) }
        assertEquals(before, trips.all().associate { it.id to recorded(it.id) })
        for (t in trips.all()) for (s in store.of(t.id)) assertTrue("$s", s.fits(t.startTime, t.endTime))
    }

    @Test fun aBackupFile_carriesThem_andAnOlderOneLeavesTheTripWaiting() = runBlocking {
        val a = drive("a", 100); fill(a); drive("b", 60)
        val file = ByteArrayOutputStream().also { backup.writeBackup(it) }.toByteArray()
        val other = HejjeDb.create(app, inMemory = true)
        try {
            val to = TripRepository(other); val x = ExtrasStore(other)
            val into = BackupManager(app, other, to, app.container.settings)
            assertEquals(2, into.read(ByteArrayInputStream(file)).added)
            assertEquals(store.of(a).sortedBy { it.kind }, x.of(to.byUuid("a")!!.id).sortedBy { it.kind })
            assertTrue(x.of(to.byUuid("b")!!.id).isEmpty()); assertEquals(Extras.KINDS.size, x.due(Extras.KINDS, now = T0).size)
            // Again, into a phone that has the trip but had not looked anything up.
            to.byUuid("a")!!.let { t -> Extras.KINDS.forEach { other.extras().put(TripExtraEntity(0, t.id, it)) } }
            assertEquals(2, into.read(ByteArrayInputStream(file)).duplicates)
            assertEquals(Extras.KINDS.size, x.of(to.byUuid("a")!!.id).size)
            // Written by a Hejje that knows nothing of them.
            val old = Codec.gunzip(file).replace(Regex(",\"extras\":\\[.*?\"\\}\\]"), "")
            assertFalse("extras" in old)
            other.clearAllTables()
            assertEquals(2, into.read(ByteArrayInputStream(Codec.gzip(old))).added)
            assertEquals(10, x.due(Extras.KINDS, now = T0).size)
        } finally { other.close() }
    }

    @Test fun progress_countsTrips_andSaysWhichCannotBeRead() = runBlocking {
        val ids = (1..3).map { drive("t$it", it * 100L) }
        fill(ids[0])
        val t = trips.trip(ids[1])!!
        for (k in Extras.KINDS) store.put(ids[1], t.startTime, t.endTime, Saved(k, Extras.UNREADABLE, "", T0, Extras.VERSION, t.startTime, t.endTime))
        val p = store.progress(Extras.KINDS).first()
        assertEquals(3, p.trips); assertEquals(1, p.waiting); assertEquals(1, p.unreadable)
    }

    @Test fun nothingFound_isKept_andNotAskedAgain() = runBlocking {
        val id = drive("a", 100)
        ExtrasWorker.run(store, Which.OLD, 0, listOf(Extras.WILD), { false }, { T0 }) { d -> Saved(d.kind, Extras.NOTHING, "test", T0, Extras.VERSION, d.startTime, d.endTime) }
        assertEquals(Extras.NOTHING, store.observe(id).first().getValue(Extras.WILD).state)
        assertTrue(store.due(listOf(Extras.WILD), now = Long.MAX_VALUE).isEmpty())
    }

    @Test fun insights_addsUpOnlyWhatIsKnown() = runBlocking {
        val a = drive("a", 100); val b = drive("b", 60); fill(a)
        val all = trips.all().associate { it.id to (it.startTime to it.endTime) }
        val s = store.sums(all)
        assertEquals(1, s.known); assertEquals(1, s.waiting)
        assertEquals(1000.0, s.roads.getValue(Extras.CITY), 0.0); assertEquals(3000.0, s.roads.getValue(Extras.HIGHWAY), 0.0)
        assertEquals(listOf("Second m", "First m"), s.lands.map { it.name }); assertEquals("Bandipur", s.wild.single().name)
        fill(b)
        assertEquals("a new one is seen", 2, store.sums(all).known); assertEquals(setOf(a, b), store.sums(all).wild.single().ids)
    }

    private companion object { const val T0 = 1_750_000_000_000L }
}
