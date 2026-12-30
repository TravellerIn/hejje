package com.canis.hejje.data

import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.canis.hejje.HejjeApp
import com.canis.hejje.data.db.PlaceEntity
import com.canis.hejje.domain.DriveSim
import com.canis.hejje.domain.Extras
import com.canis.hejje.domain.HejjeJson
import com.canis.hejje.domain.LandCover
import com.canis.hejje.domain.Wildlife
import com.canis.hejje.domain.Saved
import com.canis.hejje.domain.Zone
import com.canis.hejje.domain.roads.TileKey
import com.canis.hejje.data.Weather
import com.canis.hejje.domain.DrivePoints
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI

/** What is asked for, and what an answer that did not come is taken for. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ExtrasMakerTest {
    @get:Rule val folder = TemporaryFolder()
    private val app: HejjeApp get() = ApplicationProvider.getApplicationContext()

    /** The settings outlive a test: the next one must not start with these. */
    @After fun asBefore() = runBlocking { app.container.settings.reset() }

    private suspend fun drive(): Long = app.container.trips.insertTrip("m${System.nanoTime()}", listOf(DriveSim(t = T0, lat = 12.95, lon = 75.9).drive(900, 20f).segment()), "", null, null, emptyList())

    /** An answer that did not come is never taken for "nothing there", which would be kept for good. */
    @Test fun withoutInternet_nothingIsSaidToBeNothing() = runBlocking {
        val c = app.container
        c.settings.update { it.copy(mapWeather = true, mapLand = true, mapWildlife = true, followRoads = true) }
        val id = drive(); val t = c.trips.trip(id)!!
        val maker = ExtrasMaker(c)
        assertEquals(Extras.KINDS.toSet(), maker.kinds().toSet())
        for (k in Extras.KINDS) {
            val r = runCatching { maker.make(id, k, t.startTime, t.endTime, now = T0 + 90 * DAY) }
            if (k == Extras.LAND) assertEquals("comes with the app", Extras.DONE, r.getOrThrow()!!.state)
            else assertTrue("$k: ${r.getOrNull()?.state} ${r.exceptionOrNull()}", r.exceptionOrNull() is IOException)
        }
    }

    @Test fun whatIsTurnedOff_isNotAskedFor() = runBlocking {
        val c = app.container
        c.settings.update { it.copy(mapWeather = false, mapLand = false, mapWildlife = false, followRoads = false) }
        assertEquals(listOf(Extras.LAND), ExtrasMaker(c).kinds())
    }

    private class Web(val code: Int, val body: ByteArray = ByteArray(0)) : Interceptor {
        val asked = ArrayList<String>()
        override fun intercept(chain: Interceptor.Chain): Response {
            asked += chain.request().url.toString()
            val b = if (asked.last().contains("{") || !asked.last().contains(".pbf")) "{\"tiles\":[\"https://t.test/{z}/{x}/{y}.pbf\"]}".toByteArray() else body
            return Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("").body(b.toResponseBody()).build()
        }
        val http = OkHttpClient.Builder().addInterceptor(this).build()
    }

    /** Another time chosen in Insights stops the adding up; what was being read then is not taken for unreadable. */
    @Test fun addingUpThatWasStopped_leavesNothingOut() = runBlocking {
        val c = app.container
        val trips = List(12) { drive() }.associateWith { id -> c.trips.trip(id)!!.let { it.startTime to it.endTime } }
        for ((id, t) in trips) check(c.extras.put(id, t.first, t.second, Saved(Extras.ROAD, Extras.DONE, "test", T0, Extras.VERSION, t.first, t.second, 0, ExtraForm.spansJson(listOf(Extras.Span(t.first, t.second, Extras.CITY, 1_000.0))))))
        repeat(150) { n ->
            val store = ExtrasStore(c.db)
            val stopped = launch(Dispatchers.Default) { store.sums(trips) }
            delay(1); val until = System.nanoTime() + n * 50_000L; while (System.nanoTime() < until) Thread.onSpinWait()
            stopped.cancelAndJoin()
            assertEquals("stopped after $n", 12, store.sums(trips).known)
        }
    }

    @Test fun squaresWithAPrivatePlace_areNeverAskedFor() = runBlocking {
        val web = Web(200, byteArrayOf(26, 0))
        val home = Zone(12.9716, 77.5946, 200.0)
        val k = TileKey.of(home.lat, home.lon)
        val keys = (-1..1).flatMap { x -> (-1..1).map { y -> TileKey(k.x + x, k.y + y) } }
        val got = RoadTiles(web.http, folder.newFolder()).get(keys, listOf(home))
        assertFalse(k in got); assertTrue("the others are", got.size >= 5)
        assertTrue(web.asked.toString(), web.asked.none { it.contains("/${k.x}/${k.y}.pbf") })
    }

    @Test fun weather_sendsOnlyRoundedPlacesAndDays_andTellsNoAnswerFromNone() = runBlocking {
        val pts = List(60) { DrivePoints.Pt(12.93456 + it * .001, 77.61234, T0 + it * 60_000L, ele = 0f, piece = 0, d = 0.0) }
        val none = Web(400); assertNull(Weather.ask(none.http, pts))
        val url = none.asked.single()
        assertTrue(url, url.contains("latitude=12.9,13.0") || url.contains("latitude=12.9&") || url.contains("latitude=13.0&") || url.contains("12.9%2C13.0"))
        assertFalse(url, url.contains("12.93") || url.contains("77.61"))
        for (code in listOf(429, 500, 503)) assertTrue(runCatching { Weather.ask(Web(code).http, pts) }.exceptionOrNull() is IOException)
    }

    private val pts = List(60) { DrivePoints.Pt(12.93456 + it * .0001, 77.61234, T0 + it * 60_000L, ele = 0f, piece = 0, d = 0.0) }
    private fun answers(type: String? = null, by: (String) -> Pair<Int, ByteArray>) = OkHttpClient.Builder().addInterceptor { c ->
        val (code, b) = by(c.request().url.toString())
        Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(code).message("").body(b.toResponseBody(type?.toMediaType())).build()
    }.build()

    /** Kept for good, each of these would mean a trip without its weather. */
    @Test fun weather_aPageOrAPartOfAnAnswer_isNoAnswer() = runBlocking {
        for (body in listOf("<html>Busy</html>", "", "{\"hourly\":{\"time\":[\"2025", "{}", "[]", "{\"error\":true}", "\"no\"", "{\"hourly\":3}"))
            assertTrue(body, runCatching { Weather.ask(answers { 200 to body.toByteArray() }, pts) }.exceptionOrNull() is IOException)
        assertNull("an answer, with nothing in it", Weather.ask(answers { 200 to "{\"hourly\":{\"time\":[],\"cloud_cover\":[]}}".toByteArray() }, pts))
    }

    private val list = "{\"tiles\":[\"https://t.test/new/{z}/{x}/{y}.pbf\"]}".toByteArray()
    private val tile = byteArrayOf(26, 0)

    @Test fun roadTiles_aPageIsNoMap_isNotKept_andAKeptOneIsFetchedAgain() = runBlocking {
        val dir = folder.newFolder(); val k = TileKey(1, 2)
        for (bad in listOf("<html>Busy</html>".toByteArray(), ByteArray(0), byteArrayOf(26, 90, 1))) {
            assertTrue(runCatching { RoadTiles(answers { u -> 200 to if (".pbf" in u) bad else list }, dir).get(listOf(k)) }.exceptionOrNull() is IOException)
            assertTrue(dir.listFiles()!!.isEmpty())
        }
        assertTrue(runCatching { RoadTiles(answers { 200 to "<html>".toByteArray() }, dir).get(listOf(k)) }.exceptionOrNull() is IOException)
        java.io.File(dir, "1-2.pbf").writeText("<html>Busy</html>")
        val good = RoadTiles(answers { u -> 200 to if (".pbf" in u) tile else list }, dir)
        assertArrayEquals(tile, good.get(listOf(k)).getValue(k)); assertArrayEquals(tile, good.cached(k))
    }

    /** OpenFreeMap answers so for the sea; and an address of last week's map is gone. */
    @Test fun roadTiles_anEmptyOneIsNothingMapped_andOneNotFoundIsAskedForAtTheNewestAddress() = runBlocking {
        val k = TileKey(1, 2)
        assertEquals(0, RoadTiles(answers("application/vnd.mapbox-vector-tile") { u -> 200 to if (".pbf" in u) ByteArray(0) else list }, folder.newFolder()).get(listOf(k)).getValue(k).size)
        var lists = 0
        val moved = answers { u -> when { "/old/" in u -> 404 to ByteArray(0); ".pbf" in u -> 200 to tile; else -> 200 to if (lists++ == 0) String(list).replace("new", "old").toByteArray() else list } }
        assertArrayEquals(tile, RoadTiles(moved, folder.newFolder()).get(listOf(k)).getValue(k))
        var asked = 0
        val dir = folder.newFolder()
        val gone = RoadTiles(answers { u -> if (".pbf" in u) { asked++; 404 to ByteArray(0) } else 200 to list }, dir)
        repeat(3) { assertEquals(0, gone.get(listOf(k)).getValue(k).size) }
        assertEquals("a definite answer, not asked for forever", 2, asked)
    }

    @Test fun animals_anAnswerWithoutAList_isNotNoAnimals() = runBlocking {
        val cell = Wildlife.Cell(1, 1)
        fun records(gbif: String) = WildlifeRecords(answers { u -> 200 to (if ("gbif" in u) gbif else "{\"results\":[]}").toByteArray() }, folder.newFolder(), waitMs = 0)
        assertNull(records("{\"error\":\"busy\"}").of(cell, 6))
        assertEquals(0, records("{\"results\":[]}").of(cell, 6)!!.size)
    }

    private fun places(asked: MutableList<String>, code: Int, body: String) =
        PlaceRepository(app.container.db.places(), answers { u -> asked += u; code to body.toByteArray() }, app.container.trips, app.container.settings)

    @Test fun aNameThatCannotBeHad_isToldFromNone() = runBlocking {
        app.container.settings.update { it.copy(placeLookup = true) }
        assertTrue(runCatching { places(ArrayList(), 503, "").nameOrFail(11.1, 71.1) }.exceptionOrNull() is IOException)
        assertTrue(runCatching { places(ArrayList(), 200, "<html>").nameOrFail(11.1, 71.1) }.exceptionOrNull() is IOException)
        assertNull(places(ArrayList(), 503, "").name(11.1, 71.1))
        assertNull(places(ArrayList(), 200, "{\"error\":\"Unable to geocode\"}").nameOrFail(11.1, 71.1))
    }

    /** All around the drive forest, with an animal in every square, as if looked up before; so only the name is missing. */
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun aWildPartWhoseNameCannotBeHad_isKept_andLookedAtAgain_andOnlyARoughPlaceIsAskedFor() = runBlocking {
        val c = app.container
        c.settings.update { it.copy(mapLand = true, mapWildlife = true, placeLookup = true) }
        val id = drive(); val t = c.trips.trip(id)!!
        val png = java.io.ByteArrayOutputStream().also { o -> Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF96FA96.toInt()) }.compress(Bitmap.CompressFormat.PNG, 100, o) }.toByteArray()
        val r = c.trips.segments(id).single().data.route
        val land = java.io.File(app.cacheDir, "land").apply { mkdirs() }
        val (x, y) = LandCover.dot(12.95, 75.9, LandCover.MAX_ZOOM)
        for (dx in -1..1) for (dy in -1..1) java.io.File(land, "MODIS_Combined_L3_IGBP_Land_Cover_Type_Annual-2024-01-01-8-${x / 256 + dx}-${y / 256 + dy}.png").writeBytes(png)
        val animals = java.io.File(app.filesDir, "wildlife").apply { mkdirs() }
        val here = Wildlife.cell(12.95, 75.9)
        for (a in -3..3) for (b in -3..3) Wildlife.Cell(here.row + a, here.col + b).let { s ->
            java.io.File(animals, "${s.row}_${s.col}-6.json").writeText(HejjeJson.encodeToString(ListSerializer(Wildlife.Record.serializer()), listOf(Wildlife.Record("Gaur", "Bos gaurus", 'M', s.south + .1, s.west + .1, true, 2020))))
        }
        val now = T0 + 90 * DAY
        val first = ExtrasMaker(c).make(id, Extras.WILD, t.startTime, t.endTime, now)!!
        assertEquals(Extras.DONE, first.state); assertNull(ExtraForm.wild(first.body)!!.places.first().name)
        assertEquals("the next day once more, not at once", now + DAY, first.again)
        // Known only by the rough place: found, so nothing finer was asked for.
        for (i in 0 until r.size) PlaceRepository.keyOf(Math.round(r.lat[i] * 100) / 100.0, Math.round(r.lon[i] * 100) / 100.0).let { c.db.places().put(PlaceEntity(it, "Sakleshpur, Hassan", T0)) }
        val then = ExtrasMaker(c).make(id, Extras.WILD, t.startTime, t.endTime, now)!!
        assertEquals("Sakleshpur", ExtraForm.wild(then.body)!!.places.first().name); assertEquals(0L, then.again)
    }

    companion object {
        private const val T0 = 1_750_000_000_000L
        private const val DAY = 86_400_000L
        private var before: ProxySelector? = null
        /** No internet, wherever this runs. */
        @BeforeClass @JvmStatic fun off() {
            before = ProxySelector.getDefault()
            ProxySelector.setDefault(object : ProxySelector() {
                override fun select(uri: URI) = listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 1)))
                override fun connectFailed(uri: URI, sa: SocketAddress, e: IOException) = Unit
            })
        }
        @AfterClass @JvmStatic fun on() = ProxySelector.setDefault(before)
    }
}
