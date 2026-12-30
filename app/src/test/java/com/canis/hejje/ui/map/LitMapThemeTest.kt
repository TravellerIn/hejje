package com.canis.hejje.ui.map

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.canis.hejje.HejjeApp
import com.canis.hejje.domain.DriveLight
import com.canis.hejje.ui.components.LocalContainer
import com.canis.hejje.ui.theme.DarkPalette
import com.canis.hejje.ui.theme.LightPalette
import com.canis.hejje.ui.theme.LocalPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A drive by day on a phone in dark mode: the map once took the light theme's colours there and was never dimmed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LitMapThemeTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun aLitMap_followsThePhonesTheme() {
        val noon = 1_797_000_000_000L
        val at = List(50) { DriveLight.At(13.0 + it * 0.002, 77.6, noon + it * 20_000L) }
        val routes = listOf(MapRoute(DoubleArray(50) { at[it].lat }, DoubleArray(50) { at[it].lon }, FloatArray(50) { 15f }, time = LongArray(50) { at[it].time }))
        val seen = ArrayList<Boolean>()
        rule.setContent {
            for (p in listOf(DarkPalette, LightPalette)) CompositionLocalProvider(LocalPalette provides p, LocalContainer provides (rule.activity.application as HejjeApp).container) {
                TripMap(routes, part = 1, scene = DriveLight.scene(listOf(at)), onLook = { seen += it.topDark })
            }
        }
        rule.waitForIdle()
        assertEquals(setOf(true, false), seen.toSet())
    }

    /** The whole trip has the theme's look, by day and by night; only a part of it takes the light it had. */
    @Test fun theWholeTrip_followsTheTheme_onlyAPartItsHour() {
        val night = 1_797_000_000_000L
        val scene = DriveLight.scene(listOf(List(50) { DriveLight.At(13.0 + it * 0.002, 77.6, night + it * 20_000L) }))!!
        assertFalse(scene.allDay)
        assertNull(lightOf(scene, 0))
        assertSame(scene, lightOf(scene, 1))
    }
}
