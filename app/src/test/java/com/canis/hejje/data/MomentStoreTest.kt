package com.canis.hejje.data

import androidx.test.core.app.ApplicationProvider
import com.canis.hejje.HejjeApp
import com.canis.hejje.data.db.HejjeDb
import com.canis.hejje.data.db.ZoneEntity
import com.canis.hejje.domain.DriveSim
import com.canis.hejje.domain.RawPoint
import com.canis.hejje.obd.ObdSample
import com.canis.hejje.recording.LiveState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MomentStoreTest {
    private val db = HejjeDb.create(ApplicationProvider.getApplicationContext<HejjeApp>(), inMemory = true)
    private var now = 1_000L
    private val store = MomentStore(db) { now }
    @After fun close() = db.close()

    @Test fun oneTap_keepsOnlyWhatWasMeasuredThen() = runBlocking {
        val live = LiveState(0, false, hasFix = true, last = RawPoint(50_000, 12.9, 77.6), speed = 17f)
        store.mark(55_000, live, ObdSample(0, 0, rpm = 2100f))
        store.mark(120_000, live)                                   // the last position is over a minute old
        store.mark(130_000, live.copy(last = RawPoint(130_000, 12.9, 77.6), gap = true)) // no speed that can be shown
        val (gap, old, fresh) = db.moments().all()
        assertEquals(listOf(12.9, 17f, 2100f, 55_000L), listOf(fresh.lat, fresh.speed, fresh.rpm, fresh.time))
        assertNull(old.lat); assertNull(old.speed); assertNull(old.rpm)
        assertEquals(12.9, gap.lat!!, 0.0); assertNull(gap.speed)
    }

    @Test fun aMomentWithoutAPlace_getsItFromTheDrive_andAPlaceIsNeverMoved() = runBlocking {
        val s = DriveSim().drive(120, 15f).segment()
        val without = store.add(s.start + 60_000, null, null); val with = store.add(s.start + 60_000, 1.0, 2.0); val later = store.add(s.end + 5_000, null, null)
        store.fill(listOf(s))
        assertNotNull(db.moments().byUuid(without)!!.lat)
        assertEquals(1.0, db.moments().byUuid(with)!!.lat!!, 0.0)
        assertNull("not on that drive", db.moments().byUuid(later)!!.lat)
    }

    @Test fun ownWords_becomeKinds_alsoThoseOfStopsSavedBefore() = runBlocking {
        db.zones().upsert(ZoneEntity(0, "Shell", 1.0, 2.0, 100.0, "stop", false, purpose = "Fuel")); db.zones().upsert(ZoneEntity(0, "Nandi", 1.0, 2.0, 100.0, "stop", false, purpose = "Trek"))
        val id = store.add(5, 1.0, 2.0)
        now = 2_000; store.edit(id, "Temple", " Nandi ", "early")
        assertEquals(listOf("Temple", "Trek"), store.ownKinds.first())
        db.moments().byUuid(id)!!.let { assertEquals(listOf("Temple", "Nandi", "early", 1_000L, 2_000L), listOf(it.kind, it.name, it.note, it.createdAt, it.editedAt)) }
        val back = store.delete(id)!!
        assertEquals(0, db.moments().all().size); back(); assertEquals("Temple", db.moments().all().single().kind)
    }
}
