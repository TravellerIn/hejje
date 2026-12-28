package com.canis.hejje.desktop

import com.canis.hejje.data.FakeGithub
import com.canis.hejje.domain.Synthetic
import com.canis.hejje.sync.Content
import com.canis.hejje.sync.Engine
import com.canis.hejje.sync.Manifest
import com.canis.hejje.sync.Pack
import com.canis.hejje.sync.Things
import com.canis.hejje.sync.TripFields
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DeskTest {
    private lateinit var dir: File
    private val hub = FakeGithub().apply { longList = true }
    private val open = ArrayList<AutoCloseable>()
    private val s = Synthetic(seed = 9)

    @Before fun make() { dir = Files.createTempDirectory("desk").toFile() }
    @After fun clean() { open.forEach { runCatching { it.close() } }; dir.deleteRecursively() }

    private fun phone(n: Int) = Phone("phone $n", File(dir, "p$n"), hub, n).also { open += it }
    private suspend fun connected(name: String = "d", vault: MemoryVault = MemoryVault()) = desk(File(dir, name), hub, vault).also { open += it; assertTrue(it.state.value.error, it.connect("https://github.com/me/backup", "t")) }

    /** Everything recorded and every edit, by what it means. */
    private fun Library.all() = store.ids(Engine.TRIP).associateWith { id -> store.fields(Engine.TRIP, id).mapValues { it.value.value } to raw(id).map(Content::raw) }

    @Test fun phonesAndDesktop_endTheSame_andEditsGoBothWays() = runBlocking {
        val a = phone(0); val b = phone(1)
        a.garage(); for (n in 0..5) a.record(s.drive(n, 0)); for (n in 0..3) b.record(s.drive(n, 1))
        a.sync(); b.sync(true)
        val d = connected()
        assertTrue(d.state.value.error, d.sync())
        assertEquals(10, d.library.count(Filter())); assertEquals(0, d.state.value.waiting); assertTrue(d.state.value.verified > 0)
        val t = d.library.trips(Filter())
        d.library.setNote(t[0].id, "from the desk"); d.library.setTag(t[0].id, "Holiday", true); d.library.setPlaces(t[1].id, "Here", "There")
        a.lib.setNote(t[1].id, "from the phone")
        d.changed(); assertTrue(d.state.value.waiting > 0)
        assertTrue(d.sync()); a.sync(true); b.sync(true); assertTrue(d.sync()); a.sync(true)
        assertEquals("from the desk", a.lib.trip(t[0].id)!!.note); assertTrue("Holiday" in a.lib.trip(t[0].id)!!.tags); assertTrue("Holiday" in a.lib.tags())
        assertEquals("from the phone", d.library.trip(t[1].id)!!.note); assertEquals("There", b.lib.trip(t[1].id)!!.to)
        assertEquals(d.library.all(), a.lib.all()); assertEquals(d.library.all(), b.lib.all())
        // Each only in its own folder.
        for (path in hub.files().keys.filter { it.endsWith(Manifest.NAME) }) assertEquals(path.split('/')[2], Manifest.decode(hub.bytes(path))!!.device)
    }

    @Test fun searchAndFilters_findWhatTheyShould() = runBlocking {
        val a = phone(0); a.garage(); val b = phone(1)
        for (n in 0 until 30) a.record(s.drive(n, 0)); for (n in 0 until 5) b.record(s.drive(n, 1))
        a.sync(); b.sync()
        val d = connected(); d.sync(); val l = d.library
        val all = l.trips(Filter(), 1000)
        assertEquals(35, all.size); assertEquals(all.sortedByDescending { it.start }.map { it.id }, all.map { it.id })
        val tag = all.first { it.tags.isNotEmpty() }.tags.first()
        assertEquals(all.filter { tag in it.tags }.map { it.id }, l.trips(Filter(tag = tag), 1000).map { it.id })
        assertEquals(5, l.count(Filter(device = b.store.device)))
        val day = dayOf(all[10].start)
        assertEquals(all.filter { dayOf(it.start) == day }.map { it.id }, l.trips(Filter(from = day, to = day)).map { it.id })
        assertEquals(all.filter { it.from == "Pine Hill" || it.to == "Pine Hill" }.size, l.count(Filter(text = "pine hill")))
        val place = l.places().single()
        val near = l.trips(Filter(place = place.id), 1000)
        assertTrue(near.isNotEmpty() && near.size < 35)
        assertEquals(l.trips(Filter(), 10, 20).map { it.id }, all.drop(20).take(10).map { it.id })
        val total = l.months().sumOf { it.distanceM }
        assertEquals(all.filter { it.twin == null }.sumOf { it.distanceM }, total, 1.0)
        // As a table, whole.
        val csv = File(dir, "x.csv"); assertEquals(35, d.export(Filter(), csv)); assertEquals(1 + 35, csv.readLines().filter { it.isNotBlank() }.size)
    }

    @Test fun theListOfAnOlderVersion_isMadeAnew_withNothingLost() = runBlocking {
        val d = desk(File(dir, "old"), demoHub(File(dir, "phones").apply { mkdirs() }, 30)).also { open += it }
        assertTrue(d.connect("me/backup", "")); assertTrue(d.state.value.error, d.sync())
        val none = ByteArray(0)
        fun all(l: Library) = l.trips(Filter(), 1000).map { t -> listOf(t.id, t.trip.copy(thumb = none), t.trip.thumb.toList(), t.tags, t.source, t.twin) }
        val had = all(d.library)
        assertTrue(had.isNotEmpty())
        // As the first version left it: a list with other columns.
        val file = File(dir, "old/library.db")
        d.close()
        Jdbc(file).use { db -> db.run("DROP TABLE list"); db.run("CREATE TABLE list(id TEXT PRIMARY KEY, start INTEGER, line BLOB) WITHOUT ROWID"); com.canis.hejje.sync.Store(db).set("listVersion", "1") }
        Library(file).use { l -> assertEquals(had, all(l)); assertNull(l.check()) }
    }

    @Test fun oneDriveOnTwoPhones_isKeptTwice_andCountedOnce() = runBlocking {
        val a = phone(0); val b = phone(1)
        val x = s.drive(7, 0)
        a.record(x); b.record(Synthetic.Drive("again", x.segments.map { com.canis.hejje.domain.Segment(it.start + 3_000, it.end, com.canis.hejje.domain.SegmentData(it.data.route, it.data.profile)) }, emptyList(), "", "A", "B", emptyList(), 1, false))
        a.sync(); b.sync()
        val d = connected(); d.sync()
        assertEquals(2, d.library.count(Filter())); assertEquals(1, d.library.months().sumOf { it.trips }); assertEquals(1, d.library.twins)
        assertEquals("the one with the engine counts", "again", d.library.trips(Filter()).single { it.twin != null }.id)
        d.library.setSeparate("again", true); assertEquals(2, d.library.months().sumOf { it.trips })
        d.library.setSeparate("again", false); assertEquals(1, d.library.months().sumOf { it.trips })
    }

    @Test fun aRestore_isTheSame_andAFailedOneChangesNothing() = runBlocking {
        val a = phone(0); a.garage(); for (n in 0 until 8) a.record(s.drive(n, 0)); a.sync()
        val d = connected(); d.sync()
        d.library.setNote(d.library.trips(Filter()).first().id, "kept")
        val before = d.library.all()
        assertTrue(d.state.value.error, d.restore())
        assertEquals(before, d.library.all()); assertEquals(8, d.library.count(Filter())); assertEquals(1, d.library.places().size)
        assertTrue(File(dir, "d/${Desk.OLD}").exists())
        // A file in the repository is damaged: nothing here changes.
        val data = hub.files().keys.first { "/data/" in it }
        val good = hub.bytes(data)
        hub.change(mapOf(data to good.copyOf(good.size / 3)))
        assertFalse("a damaged file", d.restore()); assertTrue("" + d.state.value.error, "not changed" in d.state.value.error.orEmpty()); assertEquals(before, d.library.all())
        hub.change(mapOf(data to good)); assertTrue("" + d.state.value.error, d.restore()); assertEquals(before, d.library.all())
        // It goes on syncing as a device of its own.
        d.library.setNote(d.library.trips(Filter()).first().id, "after"); assertTrue(d.state.value.error, d.sync()); a.sync(true)
        assertEquals(d.library.all(), a.lib.all())
    }

    @Test fun anEditMadeWhileRestoring_isNotLost_andPagesStillReadingJustStop() = runBlocking {
        val a = phone(0); for (n in 0 until 3) a.record(s.drive(n, 0)); a.sync()
        val at = File(dir, "e"); var edit: (() -> Unit)? = null
        val http = okhttp3.OkHttpClient.Builder().addInterceptor { c -> if (File(at, "library-new.db").exists()) edit?.also { edit = null; it() }; c.proceed(c.request()) }.addInterceptor(hub).build()
        val d = Desk(at, MemoryVault(), "https://api.github.test", http).also { open += it }
        assertTrue(d.connect("me/backup", "t")); assertTrue(d.state.value.error, d.sync())
        val id = d.library.trips(Filter()).first().id
        edit = { d.library.setNote(id, "just now") }
        assertFalse(d.restore()); assertTrue("" + d.state.value.error, "meanwhile" in d.state.value.error.orEmpty())
        assertEquals("just now", d.library.trip(id)!!.note)
        assertTrue(d.state.value.error, d.sync()); val old = d.library
        assertTrue(d.state.value.error, d.restore()); assertEquals("just now", d.library.trip(id)!!.note)
        assertTrue(runCatching { old.trips(Filter()) }.exceptionOrNull() is kotlinx.coroutines.CancellationException)
    }

    @Test fun whatGoesWrong_isSaidPlainly_andNothingIsLost() = runBlocking {
        val a = phone(0); for (n in 0 until 3) a.record(s.drive(n, 0)); a.sync()
        val d = connected(); d.sync()
        val id = d.library.trips(Filter()).first().id
        d.library.setNote(id, "waiting")
        suspend fun fails(words: String) { assertFalse(d.sync()); assertTrue(d.state.value.error, words in d.state.value.error.orEmpty()); assertTrue(d.state.value.waiting > 0) }
        hub.private = false; fails("public"); hub.private = true
        hub.expired = true; fails("token"); hub.expired = false
        hub.limited = true; fails("pause"); hub.limited = false
        val path = hub.files().keys.first { it.endsWith(Manifest.NAME) && a.store.device in it }
        val good = hub.bytes(path)
        hub.change(mapOf(path to String(good).replace("\"format\":2", "\"format\":3").toByteArray())); fails("newer"); hub.change(mapOf(path to good))
        var n = 1
        while (true) { hub.dropAfter = n++; val ok = d.sync(); hub.dropAfter = -1; if (ok) break; check(n < 60) }
        a.sync(true); assertEquals("waiting", a.lib.trip(id)!!.note)
    }

    @Test fun deletedOnAPhone_isHidden_andCanComeBack() = runBlocking {
        val a = phone(0); for (n in 0 until 3) a.record(s.drive(n, 0)); a.sync()
        val d = connected(); d.sync()
        val id = d.library.trips(Filter()).first().id
        a.store.edit(Engine.TRIP, id, TripFields.DELETED, "1"); a.sync(); d.sync()
        assertEquals(2, d.library.count(Filter())); assertEquals(listOf(id), d.library.deleted())
        d.library.bringBack(id); d.sync(); assertEquals(3, d.library.count(Filter())); assertTrue(d.library.raw(id).isNotEmpty())
        a.sync(true); assertEquals("0", a.store.field(Engine.TRIP, id, TripFields.DELETED)!!.value)
    }

    /** Disconnected first, then connected to a new, empty repository. */
    @Test fun anotherRepository_getsEverything_alsoAfterDisconnecting() = runBlocking {
        val a = phone(0); a.garage(); for (n in 0..4) a.record(s.drive(n, 0)); a.sync()
        val d = connected("moves"); assertTrue(d.sync())
        d.library.setNote(d.library.trips(Filter())[0].id, "mine"); assertTrue(d.sync())
        val all = d.library.all(); val old = hub.files()
        d.disconnect(); d.close()
        val fresh = FakeGithub(name = "me/fresh").apply { longList = true }
        val e = desk(File(dir, "moves"), fresh, MemoryVault()).also { open += it }
        assertTrue(e.state.value.error, e.connect("me/fresh", "t"))
        assertEquals("nothing is there yet", 0L, e.state.value.verified)
        assertTrue(e.sync()); assertEquals(all, e.library.all()); assertEquals(old, hub.files())
        val f = desk(File(dir, "new"), fresh, MemoryVault()).also { open += it }
        assertTrue(f.connect("me/fresh", "t")); assertTrue(f.sync()); assertEquals(all, f.library.all())
    }

    @Test fun theToken_isInNoFile() = runBlocking {
        val d = desk(File(dir, "t"), hub, MemoryVault()).also { open += it }
        assertTrue(d.connect("me/backup", "github_pat_SECRET")); d.sync()
        for (f in File(dir, "t").walkTopDown().filter { it.isFile }) assertFalse(f.name, "SECRET" in f.readBytes().toString(Charsets.ISO_8859_1))
        assertNull(desk(File(dir, "u"), hub, MemoryVault()).also { open += it }.state.value.error)
    }

    @Test fun segmentsAndSightings_goToAPhone_andOneTakenBackIsNotASecond() = runBlocking {
        val dir = Files.createTempDirectory("things").toFile()
        val work = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
        try {
            val hub = demoHub(dir, 6)
            desk(File(dir, "desk"), hub).use { d ->
                assertTrue(d.connect("me/backup", "")); assertTrue(d.sync())
                val db = com.canis.hejje.AppContainer(d, work).db
                val roads = db.roadSegments()
                val made = com.canis.hejje.data.db.RoadSegmentEntity(0, "Hill", 0.1, 0.2, 0.3, 0.4, 0).let { it.copy(id = roads.upsert(it)) }
                roads.upsert(made.copy(name = "Long hill"))
                assertEquals(listOf("Long hill"), roads.all().map { it.name })
                roads.delete(made.id); assertTrue(roads.all().isEmpty())
                assertEquals(made.id, roads.upsert(made)); assertEquals(1, roads.all().size)
                val seen = com.canis.hejje.data.db.SightingEntity(0, "ELEPHANT", null, 2, 0.1, 0.2, 5_000, 6_000)
                db.sightings().upsert(seen)
                assertTrue(d.sync())
                desk(File(dir, "other"), hub).use { o ->
                    assertTrue(o.connect("me/backup", "")); assertTrue(o.sync())
                    val there = com.canis.hejje.AppContainer(o, work).db
                    assertEquals(listOf("Hill"), there.roadSegments().all().map { it.name })
                    // The names the phone gives the same things.
                    assertEquals(com.canis.hejje.sync.Things.roadId(0.1, 0.2, 0.3, 0.4), o.library.things(com.canis.hejje.sync.Things.ROAD, com.canis.hejje.domain.BackupRoadSegment.serializer()).single().first)
                    assertEquals("6000", o.library.things(com.canis.hejje.sync.Things.SIGHTING, com.canis.hejje.domain.BackupSighting.serializer()).single().first)
                    assertEquals(2, there.sightings().all().single().count)
                }
            }
        } finally { work.coroutineContext[kotlinx.coroutines.Job]!!.cancel(); dir.deleteRecursively() }
    }
}
