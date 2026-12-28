package com.canis.hejje.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.canis.hejje.data.FakeGithub
import com.canis.hejje.ui.theme.HejjeTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * As in a real window, pages are drawn on the window's thread: Compose tidies up there on its own, and drawing on
 * another thread meanwhile now and then ends in "LayoutNode not found in RectList".
 */
internal fun onWindowThread(work: () -> Unit) = try { javax.swing.SwingUtilities.invokeAndWait(work) } catch (e: java.lang.reflect.InvocationTargetException) { throw e.targetException }

/** Pictures of every page in `build/screens`, to be looked at after a change. */
class ScreenshotTest {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(name: String, d: Desk, page: Page, dark: Boolean = false, width: Int = 1280, height: Int = 900, trip: String? = null, tiles: Tiles? = null, frames: Int = if (tiles == null) 40 else 150) {
        d.set { it.copy(theme = if (dark) 2 else 1, tiles = tiles != null) }
        val job = Job()
        // One thread for the page, as in a real window: what was read elsewhere comes back to it here.
        val queue = java.util.concurrent.ConcurrentLinkedQueue<Runnable>()
        val ui = object : kotlinx.coroutines.CoroutineDispatcher() { override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) { queue += block } }
        fun turn() { while (true) (queue.poll() ?: break).run() }
        val scene = ImageComposeScene(width, height, Density(1f), coroutineContext = ui) { HejjeTheme(d.prefs.value.theme) { App(d, tiles ?: Tiles(d.http, File("none")), CoroutineScope(job + ui), Keys(), page, trip) } }
        try {
            // Pages read off the main thread: a few frames later all is there.
            var t = 0L
            repeat(frames) { turn(); scene.render(t); t += 50_000_000; Thread.sleep(25) }
            turn()
            val png = scene.render(t).encodeToData()!!.bytes
            File("build/screens").apply { mkdirs() }.resolve("$name.png").writeBytes(png)
            assertTrue(png.size > 5_000)
        } finally { scene.close(); job.cancel() }
    }

    /** Real map pictures under a made-up drive. Only when asked for (`-Dhejje.tiles=1`), as it needs the network. */
    @Test fun mapPictures() = onWindowThread {
        org.junit.Assume.assumeTrue(System.getProperty("hejje.tiles") != null)
        val dir = Files.createTempDirectory("shots").toFile()
        try {
            val d = desk(File(dir, "desk"), demoHub(dir, 9))
            runBlocking { assertTrue(d.connect("me/backup", "")); assertTrue(d.state.value.error, d.sync()) }
            // The made-up drives lie in the open sea: under them go the pictures of London, due north.
            val north = okhttp3.OkHttpClient.Builder().addInterceptor { c ->
                val (z, x, y) = c.request().url.pathSegments.map { it.removeSuffix(".png").toInt() }
                c.proceed(c.request().newBuilder().url("https://tile.openstreetmap.org/$z/$x/${y - (0.1675 * (1 shl z)).toInt()}.png").build())
            }.build()
            for (dark in listOf(false, true)) shot("tiles" + if (dark) "-dark" else "", d, Page.TRIPS, dark, tiles = Tiles(north, File(dir, "tiles")))
            d.close()
        } finally { dir.deleteRecursively() }
    }

    @Test fun everyPage() = onWindowThread {
        val dir = Files.createTempDirectory("shots").toFile()
        try {
            val hub = demoHub(dir, 150)
            val d = desk(File(dir, "desk"), hub)
            runBlocking { assertTrue(d.connect("me/backup", "")); assertTrue(d.state.value.error, d.sync()) }
            d.library.setNote(d.library.trips(Filter()).first().id, "Stopped for coffee")
            d.changed()
            val twin = d.library.trips(Filter(), 1000).first { it.twin != null }.id
            for (dark in listOf(false, true)) for (p in Page.entries) shot(p.name.lowercase() + if (dark) "-dark" else "", d, p, dark)
            shot("trip-tall", d, Page.TRIPS, height = 2000)
            val driven = d.library.trips(Filter(), 1000).first { it.fuel != null && it.hard > 0 }.id
            for (dark in listOf(false, true)) shot("trip-car" + if (dark) "-dark" else "", d, Page.TRIPS, dark, width = 1100, height = 5600, trip = driven)
            shot("trip-twin", d, Page.TRIPS, height = 1000, trip = twin)
            shot("small", d, Page.TRIPS, width = 900, height = 600)
            for (p in listOf(Page.TRIPS, Page.INSIGHTS)) shot("narrow-" + p.name.lowercase(), d, p, width = 412, height = 900)
            shot("narrow-trip", d, Page.TRIPS, width = 412, height = 900, trip = twin)
            val e = desk(File(dir, "empty"), FakeGithub())
            shot("empty", e, Page.TRIPS); shot("empty-insights", e, Page.INSIGHTS); shot("empty-backup", e, Page.BACKUP)
            hub.dropAfter = 0
            runBlocking { d.sync() }; shot("offline", d, Page.BACKUP)
            d.close(); e.close()
        } finally { dir.deleteRecursively() }
    }
}
