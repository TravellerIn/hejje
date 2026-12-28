package com.canis.hejje.data

import android.graphics.Bitmap
import com.canis.hejje.domain.DriveLight
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class LandTilesTest {
    @get:Rule val folder = TemporaryFolder()
    private val asked = CopyOnWriteArrayList<String>()
    private var online = true
    /** What is answered instead, by address. */
    private var odd: ((String) -> Pair<Int, ByteArray>?)? = null
    private val page = "<html>Busy</html>".toByteArray()

    private fun png(rgb: Int) = ByteArrayOutputStream().also { o ->
        Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF000000.toInt() or rgb) }.compress(Bitmap.CompressFormat.PNG, 100, o)
    }.toByteArray()

    /** Knows greenness up to 17 November 2026: 404 for later days. */
    private val http = OkHttpClient.Builder().addInterceptor { c ->
        if (!online) throw IOException("offline")
        val url = c.request().url.toString()
        asked += url
        odd?.invoke(url)?.let { (code, bytes) ->
            return@addInterceptor Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(code).message("").body(bytes.toResponseBody("text/html".toMediaType())).build()
        }
        val body = if ("Land_Cover" in url) png(0x96FA96) else if ("2026-12" in url) null else png(0x001801)
        Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(if (body == null) 404 else 200).message("")
            .body((body ?: ByteArray(0)).toResponseBody("image/png".toMediaType())).build()
    }.build()

    private val drive = DriveLight.Box(12.0, 76.5, 13.0, 77.6)
    private val light = DriveLight.Box(9.0, 73.5, 16.0, 80.6)
    private val time = Instant.parse("2026-12-21T06:00:00Z").toEpochMilli()

    @Test fun aRecentDrive_getsTheNewestPublishedGreenness_onceOnly() = runBlocking {
        val tiles = LandTiles(http, folder.root, "https://land.test")
        val p = tiles.around(drive, light, time)!!
        // Leaf-shedding forest at its greenest, though December's measurement is not out yet.
        val c = p[0].argb[p[0].argb.size / 2]
        assertEquals(0x78A55C, c and 0xFFFFFF)
        assertTrue(asked.any { "2026-11-17" in it })
        assertTrue(asked.none { "2026-11-01" in it })
        // Kept on the phone: nothing but the unpublished days is asked for again, and it works offline.
        asked.clear()
        tiles.around(drive, light, time)
        assertTrue(asked.all { "2026-12" in it })
        online = false
        assertEquals(p.size, tiles.around(drive, light, time)!!.size)
    }

    private val places = listOf(12.5 to 76.6, 12.9 to 77.5)

    /** A town that cannot be seen is not "no town". */
    @Test fun aPageOrNothingInsteadOfAPicture_isNoAnswer_andIsNotKept() = runBlocking {
        val tiles = LandTiles(http, folder.root, "https://land.test")
        for (answer in listOf(200 to page, 200 to ByteArray(0), 200 to png(0xFF0000).copyOf(40), 404 to page)) {
            odd = { if ("Land_Cover" in it) answer else null }
            assertTrue("$answer", runCatching { tiles.land(places, time) }.exceptionOrNull() is IOException)
            assertTrue(runCatching { tiles.ground(drive, light, time) }.exceptionOrNull() is IOException)
            assertTrue(folder.root.listFiles()!!.isEmpty())
        }
        odd = null
        assertEquals(com.canis.hejje.domain.LandCover.Kind.DECIDUOUS, tiles.land(places, time).at(12.5, 76.6))
    }

    @Test fun aBadOneThatWasKept_isFetchedAgain() = runBlocking {
        val tiles = LandTiles(http, folder.root, "https://land.test")
        tiles.land(places, time)
        folder.root.listFiles()!!.forEach { it.writeBytes(page) }
        asked.clear()
        assertEquals(com.canis.hejje.domain.LandCover.Kind.DECIDUOUS, tiles.land(places, time).at(12.5, 76.6))
        assertTrue(asked.isNotEmpty())
        asked.clear(); tiles.land(places, time); assertTrue(asked.isEmpty())
    }

    @Test fun greennessThatIsAPage_isAskedForLater_notTakenForNone() = runBlocking {
        odd = { if ("NDVI" in it && "2026-11-17" in it) 200 to page else null }
        assertTrue(LandTiles(http, folder.root, "https://land.test").ground(drive, light, time).failed)
    }

    @Test fun offline_thereIsNoPicture() = runBlocking {
        online = false
        assertNull(LandTiles(http, folder.root, "https://land.test").around(drive, light, time))
    }
}
