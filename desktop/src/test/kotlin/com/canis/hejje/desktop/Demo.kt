package com.canis.hejje.desktop

import com.canis.hejje.data.FakeGithub
import com.canis.hejje.domain.Synthetic
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files

/** Three pretend phones with made-up drives in a pretend repository. */
internal fun demoHub(dir: File, trips: Int): FakeGithub {
    val hub = FakeGithub().apply { longList = true; archives = true }
    runBlocking {
        listOf("Pixel 9", "Galaxy A55", "Old phone").forEachIndexed { i, name ->
            Phone(name, File(dir, "phone$i"), hub, i).use { p ->
                if (i == 0) p.garage()
                val s = Synthetic(seed = 3)
                for (n in 0 until trips / 3) p.record(s.drive(n * 6, i))
                // In the same car as the first phone, now and then.
                if (i == 2) for (n in 0 until 3) s.drive(n * 6, 0).let { d -> p.record(Synthetic.Drive("both-$n", d.segments.map { com.canis.hejje.domain.Segment(it.start + 4_000, it.end, com.canis.hejje.domain.SegmentData(it.data.route, it.data.profile, it.data.events)) }, emptyList(), "", d.from, d.to, emptyList(), 1, false)) }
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
    open(d, Tiles(d.http, File(dir, "tiles")))
}
