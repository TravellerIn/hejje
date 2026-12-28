package com.canis.hejje.desktop

import com.canis.hejje.data.FakeGithub
import com.canis.hejje.domain.Synthetic
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files

/** The same made-up drive elsewhere: there is nothing to see on a map of the open sea, where they are. */
internal fun Synthetic.Drive.moved(north: Double, east: Double): Synthetic.Drive {
    if (north == 0.0 && east == 0.0) return this
    fun List<Double>.by(d: Double) = map { it + d }.toDoubleArray()
    return Synthetic.Drive(uuid, segments.map { s -> com.canis.hejje.domain.Segment(s.start, s.end, com.canis.hejje.domain.SegmentData(s.data.route.let { r -> com.canis.hejje.domain.Route(r.lat.toList().by(north), r.lon.toList().by(east), r.t, r.v, r.acc) }, s.data.profile, s.data.events, obd = s.data.obd)) }, raw, note, from, to, tags, vehicle, passenger)
}

/** Three pretend phones with made-up drives in a pretend repository. */
internal fun demoHub(dir: File, trips: Int, north: Double = 0.0, east: Double = 0.0): FakeGithub {
    val hub = FakeGithub().apply { longList = true; archives = true }
    runBlocking {
        listOf("Pixel 9", "Galaxy A55", "Old phone").forEachIndexed { i, name ->
            Phone(name, File(dir, "phone$i"), hub, i).use { p ->
                if (i == 0) p.garage()
                val s = Synthetic(seed = 3)
                for (n in 0 until trips / 3) p.record(s.drive(n * 6, i).moved(north, east))
                // In the same car as the first phone, now and then.
                if (i == 2) for (n in 0 until 3) s.drive(n * 6, 0).moved(north, east).let { d -> p.record(Synthetic.Drive("both-$n", d.segments.map { com.canis.hejje.domain.Segment(it.start + 4_000, it.end, com.canis.hejje.domain.SegmentData(it.data.route, it.data.profile, it.data.events)) }, emptyList(), "", d.from, d.to, emptyList(), 1, false)) }
                p.sync()
            }
        }
    }
    return hub
}

fun main() {
    val dir = Files.createTempDirectory("hejje-demo").toFile()
    Runtime.getRuntime().addShutdownHook(Thread { dir.deleteRecursively() })
    val d = desk(File(dir, "desk"), demoHub(dir, 150))
    d.set { it.copy(repo = "me/backup") }
    open(d)
}
