package com.canis.hejje.ui.share

import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.canis.hejje.domain.DriveSim
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
class ShareCardTest {
    @Test fun roadTrip_rendersTheShareImage() {
        // A loop out of the city and back, then off to another town, like a long night drive.
        val sim = DriveSim()
        sim.heading = 230.0
        sim.drive(300, 14f, turnPerSec = 0.08).drive(900, 27f, turnPerSec = -0.03).drive(400, 16f, turnPerSec = 0.35)
        sim.drive(900, 22f, turnPerSec = 0.02).drive(500, 15f, turnPerSec = -0.12).drive(200, 9f, turnPerSec = 0.9)
        sim.heading = 330.0
        sim.drive(1100, 24f, turnPerSec = 0.02)
        val seg = sim.segment()
        val content = ShareCard.Content(
            listOf(seg.data.route), "Fri 25 Dec 17:05 – Sat 26 Dec 2026 07:57", "1,376", "km",
            listOf(ShareCard.Stat("Time", "12 h 48 min"), ShareCard.Stat("Avg moving", "49 km/h"), ShareCard.Stat("Top speed", "124 km/h"), ShareCard.Stat("Fluidity", "98 / 100")),
        )
        // No map engine here: a grey land stands in for it, and shows that the drive lies on it as the frame says.
        val land = Bitmap.createBitmap(1080, 888, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFE8EEDF.toInt()) }
        File("build/screens").mkdirs()
        for (bySpeed in listOf(true, false)) {
            val bitmap = ShareCard.render(ApplicationProvider.getApplicationContext(), content, land, bySpeed)
            assertEquals(ShareCard.WIDTH, bitmap.width)
            assertEquals(ShareCard.HEIGHT, bitmap.height)
            // Always light, also on a dark phone.
            assertEquals(0xFFFFFFFF.toInt(), bitmap.getPixel(4, ShareCard.HEIGHT - 4))
            File("build/screens/share-card${if (bySpeed) "" else "-plain"}.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test fun theDriveLiesWhereTheMapEngineDrawsIt() {
        val r = DriveSim().drive(600, 20f, turnPerSec = .2).segment().data.route
        val f = PaperFrame.around(listOf(r), 360, 296, 40)!!
        for (i in 0 until r.size) {
            org.junit.Assert.assertTrue(f.x(r.lon[i]) in 39.5f..320.5f)
            org.junit.Assert.assertTrue(f.y(r.lat[i]) in 39.5f..256.5f)
        }
        // The world is 512 points wide at zoom 0 and the middle of the frame is where it says: Web Mercator.
        val w = PaperFrame(0.0, 0.0, 0.0, 512, 512)
        assertEquals(512f, w.x(180.0), .01f)
        assertEquals(0f, w.y(85.0511287798), .01f)
        assertEquals(256f, w.y(0.0), .01f)
        // A drive that never left its street still gets a map, and nothing at all gets none.
        assertEquals(15.0, PaperFrame.around(listOf(DriveSim().idle(5).segment().data.route), 360, 296, 40)!!.zoom, .001)
        org.junit.Assert.assertNull(PaperFrame.around(emptyList(), 360, 296, 40))
    }
}
