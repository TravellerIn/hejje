package com.canis.hejje.desktop

import com.canis.hejje.data.FakeGithub
import com.canis.hejje.domain.Synthetic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Three phones with a lot of trips each, on one desktop: `-Dhejje.scale=4400` is about five years. The times are this computer's. */
class DeskScaleTest {
    private inline fun <T> timed(what: String, work: () -> T): T { val t = System.nanoTime(); return work().also { println("SCALE %-34s %8.1f ms".format(what, (System.nanoTime() - t) / 1e6)) } }
    private fun used() = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() } / 1_048_576

    @Test fun manyTrips_ofThreePhones(): Unit = runBlocking {
        val each = System.getProperty("hejje.scale")?.toInt() ?: 20
        val dir = File("build/scale").absoluteFile.apply { deleteRecursively(); mkdirs() }
        try {
            val hub = FakeGithub(disk = File(dir, "hub")).apply { longList = true; archives = true }
            val s = Synthetic(seed = 4)
            val recorded = (0..2).map { p ->
                async(Dispatchers.Default) {
                    Phone("phone $p", File(dir, "p$p"), hub, p).also { phone -> for (n in 0 until each) s.drive(n, p).let { if (it.segments.isNotEmpty()) phone.record(it) } }
                }
            }.awaitAll()
            val total = recorded.sumOf { it.store.ids(com.canis.hejje.sync.Engine.TRIP).size }
            recorded.forEachIndexed { i, p -> p.sync(); p.close(); File(dir, "p$i").deleteRecursively() }
            val d = desk(File(dir, "desk"), hub)
            d.set { it.copy(repo = "me/backup") }
            System.gc()
            println("SCALE trips $total, heap before ${used()} MB")
            var top = 0L
            val watch = Thread { try { while (true) { top = maxOf(top, used()); Thread.sleep(20) } } catch (_: InterruptedException) {} }.apply { isDaemon = true; start() }
            timed("first sync") { assertTrue("" + d.state.value.error, d.sync()) }
            watch.interrupt()
            val l = d.library
            assertEquals(total, l.count(Filter()))
            println("SCALE heap highest $top MB, library ${File(dir, "desk/library.db").length() / 1_048_576} MB")
            repeat(2) { timed("first page of the list") { l.trips(Filter()) } }
            timed("last page of the list") { l.trips(Filter(), offset = total - 50) }
            repeat(2) { timed("search") { l.trips(Filter(text = "coast")); l.count(Filter(text = "coast")) } }
            repeat(2) { timed("opening the newest trip") { l.open(l.trips(Filter(), limit = 1).single().id) } }
            val long = l.trips(Filter(), limit = total).maxBy { it.distanceM }.id
            repeat(2) { timed("opening the longest trip") { l.open(long) } }
            timed("totals by month") { l.months() }
            repeat(2) { timed("all trips, for Insights") { l.everything() } }
            timed("every drive, one by one, for the roads") { l.everything().forEach { l.segments(it.trip.uuid) } }
            timed("sync with nothing new") { assertTrue(d.sync()) }
            l.setNote(long, "changed"); timed("sync of one changed note") { assertTrue(d.sync()) }
            timed("full check") { assertEquals(null, l.check()) }
        } finally { dir.deleteRecursively() }
    }
}
