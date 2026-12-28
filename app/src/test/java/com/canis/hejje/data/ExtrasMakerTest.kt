package com.canis.hejje.data

import androidx.test.core.app.ApplicationProvider
import com.canis.hejje.HejjeApp
import com.canis.hejje.domain.DriveSim
import com.canis.hejje.domain.Extras
import com.canis.hejje.domain.Zone
import com.canis.hejje.domain.roads.TileKey
import com.canis.hejje.replay.Weather
import com.canis.hejje.domain.Replay
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.AfterClass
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

    @Test fun squaresWithAPrivatePlace_areNeverAskedFor() = runBlocking {
        val web = Web(200, byteArrayOf(1))
        val home = Zone(12.9716, 77.5946, 200.0)
        val k = TileKey.of(home.lat, home.lon)
        val keys = (-1..1).flatMap { x -> (-1..1).map { y -> TileKey(k.x + x, k.y + y) } }
        val got = RoadTiles(web.http, folder.newFolder()).get(keys, listOf(home))
        assertFalse(k in got); assertTrue("the others are", got.size >= 5)
        assertTrue(web.asked.toString(), web.asked.none { it.contains("/${k.x}/${k.y}.pbf") })
    }

    @Test fun weather_sendsOnlyRoundedPlacesAndDays_andTellsNoAnswerFromNone() = runBlocking {
        val pts = List(60) { Replay.Pt(12.93456 + it * .001, 77.61234, T0 + it * 60_000L, ele = 0f, piece = 0, d = 0.0) }
        val none = Web(400); assertNull(Weather.ask(none.http, pts))
        val url = none.asked.single()
        assertTrue(url, url.contains("latitude=12.9,13.0") || url.contains("latitude=12.9&") || url.contains("latitude=13.0&") || url.contains("12.9%2C13.0"))
        assertFalse(url, url.contains("12.93") || url.contains("77.61"))
        for (code in listOf(429, 500, 503)) assertTrue(runCatching { Weather.ask(Web(code).http, pts) }.exceptionOrNull() is IOException)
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
