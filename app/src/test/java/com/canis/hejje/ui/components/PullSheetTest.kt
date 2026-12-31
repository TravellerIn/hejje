package com.canis.hejje.ui.components

import androidx.compose.runtime.mutableStateOf
import com.canis.hejje.ui.components.PullSheet.Stop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Test

class PullSheetTest {
    private val stops = floatArrayOf(500f, 900f, 1500f)

    @Test fun lettingGo_restsAtTheNearestStop() {
        assertEquals(Stop.UP, PullSheet.next(650f, 0f, stops))
        assertEquals(Stop.MIDDLE, PullSheet.next(750f, 100f, stops))
        assertEquals(Stop.DOWN, PullSheet.next(1300f, -100f, stops))
    }

    @Test fun aFlick_goesToTheNextStopItsWay_andNoFurther() {
        assertEquals(Stop.MIDDLE, PullSheet.next(1450f, -3000f, stops))
        assertEquals(Stop.UP, PullSheet.next(890f, -3000f, stops))
        assertEquals(Stop.MIDDLE, PullSheet.next(510f, 3000f, stops))
        assertEquals(Stop.DOWN, PullSheet.next(910f, 3000f, stops))
        assertEquals(Stop.DOWN, PullSheet.next(1500f, 3000f, stops))
    }

    @Test fun aLowScreen_whereStopsMeet_staysInside() {
        val low = floatArrayOf(230f, 230f, 260f)
        assertEquals(Stop.DOWN, PullSheet.next(230f, 3000f, low))
        assertEquals(230f, low[PullSheet.next(260f, -3000f, low).ordinal])
    }

    @Test fun aGraphTouched_staysUnderTheFinger_whileTheMapComesOut() {
        fun sheet() = PullSheet(CoroutineScope(Dispatchers.Unconfined), mutableStateOf(Stop.UP), still = true).also { it.measure(200f, 1100f, 1800f) }
        // Where on the screen the touched spot is after: the edge, and how far the page was scrolled.
        fun after(at: Float, canScroll: Float = 9_000f): Pair<Float, Float> {
            val s = sheet()
            var scrolled = 0f
            s.uncover(at, keep = 400f, least = 720f, most = 1_750f) { d -> minOf(d, canScroll - scrolled).also { scrolled += it } }
            assertEquals(Stop.MIDDLE, s.rest)
            return s.top to s.top + at - scrolled
        }
        assertEquals("far down: half the map, nothing moves", 1100f to 1500f, after(1300f))
        assertEquals("half way: the edge stops above the graph", 900f to 1300f, after(1100f))
        assertEquals("high up: it comes down as little as the map needs", 720f to 1120f, after(500f))
        assertEquals("the end of the page: never off the screen", 1750f, after(1400f, canScroll = 0f).second)
        val s = sheet().also { it.go(Stop.MIDDLE) }
        s.uncover(500f, 400f, 720f, 1_750f) { error("the map is there already") }
        assertEquals(1100f, s.top)
    }

    @Test fun pulling_stopsAtTheEnds_andTellsWhatItUsed() {
        val s = PullSheet(CoroutineScope(Dispatchers.Unconfined), mutableStateOf(Stop.MIDDLE), still = true)
        s.measure(500f, 900f, 1500f)
        assertEquals(900f, s.top)
        assertEquals(-400f, s.drag(-450f))
        assertEquals(1000f, s.drag(5000f))
        s.go(Stop.MIDDLE)
        assertEquals(900f, s.top)
        // Turning the phone keeps the stop, not the pixels.
        s.measure(230f, 300f, 600f)
        assertEquals(300f, s.top)
    }
}
