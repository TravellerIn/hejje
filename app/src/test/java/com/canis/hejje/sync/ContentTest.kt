package com.canis.hejje.sync

import com.canis.hejje.domain.BackupSegment
import com.canis.hejje.domain.Synthetic
import com.canis.hejje.domain.Segment
import com.canis.hejje.domain.RoadFit
import com.canis.hejje.domain.SegmentData
import com.canis.hejje.domain.TripRaw
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.StructureKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** A drive's name is made from what is in it: nothing in it may be forgotten, and it must be the same after a round trip. */
class ContentTest {
    /** A field added to a drive must also be added to [Content], or two different drives could get one name. */
    @OptIn(ExperimentalSerializationApi::class)
    @Test fun everyField_isPartOfTheName() {
        fun names(d: SerialDescriptor, at: String, out: MutableList<String>) {
            if (d.kind != StructureKind.CLASS) { for (i in 0 until d.elementsCount) names(d.getElementDescriptor(i), at, out); return }
            for (i in 0 until d.elementsCount) { out += "$at${d.getElementName(i)}"; names(d.getElementDescriptor(i), "$at${d.getElementName(i)}.", out) }
        }
        val route = listOf("lat", "lon", "t", "v", "acc")
        val expected = listOf("start", "end", "data") + (
            listOf("route") + route.map { "route.$it" } + listOf("profile") + listOf("stepMs", "dist", "moving", "vmax", "alt", "a2", "sensorMs", "sacc", "lat").map { "profile.$it" } +
                listOf("events") + listOf("brake", "tMs", "lat", "lon", "peak").map { "events.$it" } + listOf("baro", "obd") +
                listOf("covered", "rpm", "rpmMax", "rpmMoving", "movingMs", "idleMs", "fuel", "idleFuel", "coolant", "volts", "speed", "coolantStart", "voltStart", "fuelUnit", "hasFuel", "mil", "codes", "lane", "lugMs", "hasLoad", "fuelMs").map { "obd.$it" } +
                listOf("lean", "startGap") + START_GAP.map { "startGap.$it" } + listOf("roads", "roads.ver", "roads.share", "roads.gpsRoute") + route.map { "roads.gpsRoute.$it" } + "roads.gpsDist"
            ).map { "data.$it" }
        assertEquals(expected, ArrayList<String>().also { names(BackupSegment.serializer().descriptor, "", it) })
        assertEquals(listOf("start", "end", "t", "lat", "lon", "gps", "state", "obdT", "obd", "mil", "codes"), ArrayList<String>().also { names(TripRaw.serializer().descriptor, "", it) })
    }

    @Test fun aRoundTrip_changesNothing() {
        val s = Synthetic(seed = 5)
        for (n in 0 until 12) {
            val d = s.drive(n, phone = n % 3)
            assertEquals(Content.drive(d.segments), Content.drive(Content.decode(Content.encode(d.segments))))
            d.raw.forEach { assertEquals(Content.raw(it), Content.raw(Content.decodeRaw(Content.encode(it)))) }
        }
    }

    @Test fun onlyTheRoads_makeAnotherBody_butTheSameDrive() {
        val seg = Synthetic(seed = 5).drive(3).segments.first()
        val r = seg.data.route
        val fitted = Segment(seg.start, seg.end, seg.data.copy(route = com.canis.hejje.domain.Route(DoubleArray(r.size) { r.lat[it] + 1e-5 }, r.lon, r.t, r.v, r.acc), roads = RoadFit(4, 0.9f, r, seg.data.profile.dist)))
        val a = DriveRef.of(listOf(seg)); val b = DriveRef.of(listOf(fitted))
        assertEquals(a.gps, b.gps); assertNotEquals(a.body, b.body); assertEquals(4, b.ver)
        val cut = Segment(seg.start, seg.end - 1, seg.data)
        assertNotEquals(a.gps, DriveRef.of(listOf(cut)).gps)
    }

    private companion object { val START_GAP = listOf("lat", "lon", "from") }
}
