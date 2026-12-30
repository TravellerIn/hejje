package com.canis.hejje.ui.share

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.core.app.ApplicationProvider
import com.canis.hejje.domain.Formatter
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class LogbookTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(d: Int, h: Int, m: Int) = ZonedDateTime.of(2026, 12, d, h, m, 0, 0, zone).toInstant().toEpochMilli()
    private fun row(d: Int, h: Int, purpose: String = "", gap: Long = 0, car: String = "Swift", parked: Long = 0) = LogRow(
        at(d, h, 5), at(d, h + 1, 5) + parked, "Indiranagar", if (d % 3 == 0) null else "Whitefield", purpose, car, false, listOf("Work"), 18_446.0, 55 * 60_000L, 40 * 60_000L, parked, gap,
    )

    @Test fun csv_hasEveryTrip_inOrder_andSaysWhatIsNotKnown() {
        val lines = Logbook.csv(listOf(row(9, 18), row(2, 8, "Client visit, \"Acme\"", gap = 120_000, parked = 3_600_000)), miles = false, zone).removePrefix("\uFEFF").trim().split("\r\n")
        assertEquals("date,start,end_date,end,from,to,purpose,vehicle,passenger,tags,km,time_min,moving_min,parked_min,not_measured_min", lines[0])
        assertEquals("2026-12-02,08:05,2026-12-02,10:05,Indiranagar,Whitefield,\"Client visit, \"\"Acme\"\"\",Swift,no,Work,18.446,55,40,60,2", lines[1])
        // No name and no purpose are empty, not made up.
        assertEquals("2026-12-09,18:05,2026-12-09,19:05,Indiranagar,,,Swift,no,Work,18.446,55,40,0,0", lines[2])
        assertEquals(3, lines.size)
        assertTrue(Logbook.csv(listOf(row(1, 1)), miles = true, zone).contains(",11.462,"))
    }

    @Test fun span_isSaidShortly() {
        fun d(m: Int, day: Int, y: Int = 2026) = LocalDate.of(y, m, day)
        assertEquals("December 2026", Logbook.span(d(12, 1), d(12, 31)))
        assertEquals("1 – 30 December 2026", Logbook.span(d(12, 1), d(12, 30)))
        assertEquals("5 December 2026", Logbook.span(d(12, 5), d(12, 5)))
        assertEquals("28 November – 3 December 2026", Logbook.span(d(11, 28), d(12, 3)))
        assertEquals("28 December 2026 – 3 January 2027", Logbook.span(d(12, 28), d(1, 3, 2027)))
    }

    @Test fun pages() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val dir = File("build/screens").apply { mkdirs() }
        fun draw(name: String, rows: List<LogRow>): Int {
            val p = Logbook.paper(context, "December 2026")
            var pages = 0
            p.draw(Logbook.blocks(p, "December 2026", "My vehicles  ·  Work", rows, Formatter(), zone)) { i ->
                pages = i + 1
                val b = Bitmap.createBitmap(Paper.WIDTH * 2, Paper.HEIGHT * 2, Bitmap.Config.ARGB_8888)
                shots += File(dir, "$name-${i + 1}.png") to b
                Canvas(b).apply { scale(2f, 2f) }
            }
            return pages
        }
        val month = (1..28).flatMap { d -> listOf(row(d, 8, if (d % 2 == 0) "Client visit in Whitefield, long enough to be cut" else ""), row(d, 18, gap = if (d == 4) 240_000 else 0)) }
        assertTrue(draw("logbook", month) >= 2)
        assertEquals(1, draw("logbook-two-cars", listOf(row(3, 8, "Airport", parked = 7_200_000), row(5, 9, car = "Activa"))))
        shots.forEach { (f, b) -> f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    private val shots = ArrayList<Pair<File, Bitmap>>()
}
