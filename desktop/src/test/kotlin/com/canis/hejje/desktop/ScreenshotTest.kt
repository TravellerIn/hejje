package com.canis.hejje.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.canis.hejje.data.FakeGithub
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Pictures of every page in `build/screens`, to be looked at after a change. */
class ScreenshotTest {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(name: String, d: Desk, page: Page, dark: Boolean = false, width: Int = 1280, height: Int = 900, trip: String? = null) {
        d.set { it.copy(theme = if (dark) 2 else 1, tiles = false) }
        val job = Job()
        // One thread for the page, as in a real window: what was read elsewhere comes back to it here.
        val queue = java.util.concurrent.ConcurrentLinkedQueue<Runnable>()
        val ui = object : kotlinx.coroutines.CoroutineDispatcher() { override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) { queue += block } }
        fun turn() { while (true) (queue.poll() ?: break).run() }
        val scene = ImageComposeScene(width, height, Density(1f), coroutineContext = ui) { HejjeTheme(d.prefs.value.theme) { App(d, Tiles(d.http, File("none")), CoroutineScope(job + ui), Keys(), page, trip) } }
        try {
            // Pages read off the main thread: a few frames later all is there.
            var t = 0L
            repeat(40) { turn(); scene.render(t); t += 50_000_000; Thread.sleep(25) }
            turn()
            val png = scene.render(t).encodeToData()!!.bytes
            File("build/screens").apply { mkdirs() }.resolve("$name.png").writeBytes(png)
            assertTrue(png.size > 5_000)
        } finally { scene.close(); job.cancel() }
    }

    @Test fun everyPage() {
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
            shot("trip-twin", d, Page.TRIPS, height = 1000, trip = twin)
            shot("small", d, Page.TRIPS, width = 900, height = 600)
            val e = desk(File(dir, "empty"), FakeGithub())
            shot("empty", e, Page.TRIPS); shot("empty-insights", e, Page.INSIGHTS); shot("empty-backup", e, Page.BACKUP)
            hub.dropAfter = 0
            runBlocking { d.sync() }; shot("offline", d, Page.BACKUP)
            d.close(); e.close()
        } finally { dir.deleteRecursively() }
    }
}
