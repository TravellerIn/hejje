package com.canis.hejje.ui

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.canis.hejje.HejjeApp
import com.canis.hejje.MainActivity
import com.canis.hejje.data.ExtraForm
import com.canis.hejje.data.ExtrasMaker
import com.canis.hejje.domain.DriveSim
import com.canis.hejje.domain.Extras
import com.canis.hejje.domain.Saved
import com.canis.hejje.domain.SavedWild
import com.canis.hejje.domain.Segment
import com.canis.hejje.obd.FuelType
import com.canis.hejje.obd.ObdHealth
import com.canis.hejje.obd.ObdSample
import com.canis.hejje.obd.ObdTrack
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Everything that is kept with a trip, as it shows on the trip's page, in Insights and in Settings. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
class ExtrasScreensTest {
    private val app: HejjeApp get() = ApplicationProvider.getApplicationContext()

    @get:Rule(order = 0)
    val seed = object : ExternalResource() {
        override fun before() { WorkManagerTestInitHelper.initializeTestWorkManager(app); runBlocking { seed() } }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<MainActivity>()

    private var long = 0L
    private var short = 0L

    private suspend fun seed() {
        val c = app.container
        c.settings.update { it.copy(onboardingDone = true, placeLookup = false, mapWeather = false, mapLand = true, mapWildlife = true, carName = "My Car", carAddress = "00:11:22:33:44:55", obdEnabled = true, miles = false) }
        val hour = 3_600_000L
        // West from Hassan down the Ghats, some 125 km.
        val sim = DriveSim(t = System.currentTimeMillis() - 26 * hour, lat = 12.95, lon = 76.35, pressureAtStart = 905f).apply { heading = 270.0 }
        repeat(10) { sim.drive(440, 27f, accel = 2f).drive(15, 8f, accel = 2f) }
        val s = sim.segment()
        val samples = sim.points.map { p -> ObdSample(p.t, 0, p.speed * 3.6f, 1000f + p.speed * 70, 88f, 40f, maf = 11f, volts = 14f) }
        val track = ObdTrack.build(samples, s.start, s.data.profile.stepMs, s.data.profile.size, FuelType.DIESEL, 1500, ObdHealth(true, listOf("P0420", "P0299", "P1351", "P0ZZZ")))
        long = c.trips.insertTrip("long", listOf(Segment(s.start, s.end, s.data.let { d -> com.canis.hejje.domain.SegmentData(d.route, d.profile, d.events, d.baro, track) })), "", "Hassan", "Mangaluru", emptyList())
        short = c.trips.insertTrip("short", listOf(DriveSim(t = System.currentTimeMillis() - 5 * hour, lat = 12.97, lon = 77.59).drive(500, 11f).segment()), "", "Koramangala", "Hebbal", emptyList())
        c.trips.insertTrip("waits", listOf(DriveSim(t = System.currentTimeMillis() - 50 * hour, lat = 12.97, lon = 77.59).drive(500, 11f).segment()), "", "Hebbal", "Yelahanka", emptyList())
        for (id in listOf(long, short)) {
            val t = c.trips.trip(id)!!
            suspend fun keep(kind: String, state: Int, body: String?) = check(c.extras.put(id, t.startTime, t.endTime, Saved(kind, state, "test", t.endTime, Extras.VERSION, t.startTime, t.endTime, 0, body)))
            check(c.extras.put(id, t.startTime, t.endTime, ExtrasMaker(c).make(id, Extras.LAND, t.startTime, t.endTime)!!))
            val parts = if (id == long) listOf(Extras.CITY to .08, Extras.HIGHWAY to .74, Extras.MAIN to .12, Extras.SMALL to .03, Extras.UNKNOWN to .03) else listOf(Extras.CITY to 1.0)
            var at = 0.0
            val time = t.endTime - t.startTime
            keep(Extras.ROAD, Extras.DONE, ExtraForm.spansJson(parts.mapIndexed { i, (k, p) -> val from = at; at += p; Extras.Span(t.startTime + (from * time).toLong(), if (i == parts.lastIndex) t.endTime else t.startTime + (at * time).toLong(), k, p * t.distanceM) }))
            keep(Extras.WILD, if (id == long) Extras.DONE else Extras.NOTHING, if (id != long) null else ExtraForm.wildJson(SavedWild(6, listOf(
                SavedWild.Place((0..9).map { t.startTime + time / 2 + it * 60_000L }, List(10) { 12.95 }, List(10) { 75.7 - it * .015 }, 16.0, "EVERGREEN", null, listOf(SavedWild.Kind("Malabar giant squirrel", "Ratufa indica", "SQUIRREL", 4)), emptyList(), listOf(2015, 2023), null, "Sakleshpur"),
            ))))
        }
    }

    private fun await(text: String) {
        rule.mainClock.advanceTimeBy(1_500)
        rule.waitUntil(15_000) { rule.mainClock.advanceTimeBy(100); rule.onAllNodesWithText(text, substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        rule.mainClock.advanceTimeBy(1_500)
    }
    private fun scrollTo(text: String) {
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(text, substring = true))
        rule.mainClock.advanceTimeBy(1_500); rule.waitForIdle()
    }
    private fun shot(name: String) {
        rule.mainClock.advanceTimeBy(3_000); rule.waitForIdle()
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        File(File("build/screens").apply { mkdirs() }, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun open(to: String) {
        await("This week")
        rule.waitUntil(20_000) { rule.onAllNodes(androidx.compose.ui.test.hasTestTag(com.canis.hejje.ui.trips.TRIPS_READY)).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(to, substring = true))
        rule.onAllNodesWithText(to, substring = true).onFirst().performClick()
        await("Distance")
    }

    private fun longDrive(look: String) {
        open("Mangaluru")
        rule.waitUntil(15_000) { rule.mainClock.advanceTimeBy(200); runCatching { scrollTo("Road details") }.isSuccess }
        rule.onNodeWithText("Highway").assertExists(); rule.onNodeWithText("City").assertExists(); rule.onNodeWithText("km not known", substring = true).assertExists()
        shot("extras-roads$look")
        scrollTo("The land you crossed")
        rule.onNodeWithText("Western Ghats").assertExists()
        shot("extras-land$look")
        scrollTo("P0420")
        rule.waitUntil(20_000) { rule.mainClock.advanceTimeBy(100); rule.onAllNodesWithText("Catalyst System", substring = true).fetchSemanticsNodes().isNotEmpty() }
        scrollTo("P0ZZZ")
        rule.onNodeWithText("A code of the car’s maker", substring = true).assertExists()
        rule.onNodeWithText("Not in Hejje’s list", substring = true).assertExists()
        shot("extras-codes$look")
    }

    @Test fun aLongDrive_showsItsRoads_itsLandscapes_andWhatItsCodesMean() = longDrive("")
    @Test @Config(qualifiers = "+night") fun aLongDrive_dark() = longDrive("-dark")
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 1.3f) fun aLongDrive_onASmallPhone() = longDrive("-small")

    @Test fun aShortDrive_hasNoLandscapes_andOneThatWaits_saysNothing() {
        open("Koramangala"); scrollTo("Road details")
        rule.onNodeWithText("The land you crossed").assertDoesNotExist()
        rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        open("Yelahanka"); scrollTo("Speed")
        assertEquals("nothing is guessed", true, runCatching { scrollTo("Road details") }.isFailure)
    }

    private fun insights(look: String) {
        await("This week"); rule.onNodeWithText("Insights").performClick(); await("Per trip")
        rule.onNodeWithText("All").performClick(); await("Since")
        rule.waitUntil(15_000) { rule.mainClock.advanceTimeBy(200); runCatching { scrollTo("Kinds of road") }.isSuccess }
        rule.onNodeWithText("of 3 trips", substring = true).assertExists()
        shot("extras-insights$look")
        scrollTo("Landscapes"); shot("extras-insights-land$look")
    }

    @Test fun insights_addsThemUp_andSaysOfHowManyTrips() = insights("")
    @Test @Config(qualifiers = "+night") fun insights_dark() = insights("-dark")
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 1.3f) fun insights_onASmallPhone() = insights("-small")

    private fun settings(look: String) {
        await("This week"); rule.onNodeWithText("Settings").performClick(); await("Places and privacy")
        scrollTo("Backup"); rule.onNodeWithText("Backup").performClick(); await("Trip details"); scrollTo("Database health"); shot("extras-settings$look")
        rule.onNodeWithText("Database health").performClick()
        await("On this device")
        rule.onNodeWithText("3 of 3 can be opened").assertExists(); rule.onNodeWithText("No damage found").assertExists()
        shot("health$look")
    }

    @Test fun settings_showProgressAndTheDatabasesHealth() = settings("")
    @Test @Config(qualifiers = "+night") fun settings_dark() = settings("-dark")
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 1.3f) fun settings_onASmallPhone() = settings("-small")
}
