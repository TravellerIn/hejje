package com.canis.hejje.domain

import com.canis.hejje.data.ExtraForm
import com.canis.hejje.domain.roads.RoadNet
import com.canis.hejje.domain.roads.TileKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** How the kinds of road and the landscapes of a drive are told, and what the fault codes mean. */
class ExtrasRulesTest {
    private val key = TileKey(11724, 7599)
    private val net = RoadNet.build(mapOf(key to javaClass.getResource("/roads/14-11724-7599.pbf")!!.readBytes()), TileKey.lat(key.y + 0.5), TileKey.lon(key.x + 0.5), bicycle = false)
    private val lands = kotlinx.serialization.json.Json.decodeFromString<List<Reserve>>(File("src/main/assets/landscapes.json").readText())
    private val codes = FaultCodes(File("src/main/assets/${FaultCodes.FILE}").readText())

    /** Along the longest road of one of [classes] in a real piece of the map. */
    private fun along(vararg classes: String, off: Double = 0.0): Segment {
        val road = net.pieces.filter { it.cls in classes }.maxByOrNull { it.length }!!
        val n = (road.length / 10).toInt()
        return segment((0..n).map { net.pointAt(road, it * 10.0).let { (x, y) -> net.lat(y + off) to net.lon(x + off) } })
    }

    private fun segment(at: List<Pair<Double, Double>>, start: Long = 1_700_000_000_000L): Segment {
        val raw = at.mapIndexed { i, (la, lo) -> RawPoint(start + i * 1000L, la, lo, speed = if (i == 0) 0f else Geo.distance(at[i - 1].first, at[i - 1].second, la, lo).toFloat(), acc = 4f) }
        return TripProcessor.process(raw, raw.first().t, raw.last().t)!!
    }

    private fun share(s: List<Extras.Span>, v: String) = (Extras.sums(s)[v] ?: 0.0) / s.sumOf { it.m }

    @Test fun roads_byTheirClass_andTheCityWhereverItIs() {
        val main = along("primary", "trunk")
        val out = Extras.roads(main, net, emptyList()) { _, _ -> false }
        assertTrue("highway ${Extras.sums(out)}", share(out, Extras.HIGHWAY) > 0.9)
        assertEquals("all of the trip's own distance", main.data.profile.dist.sum().toDouble(), out.sumOf { it.m }, 1.0)
        assertEquals(main.start, out.first().from); assertEquals(main.end, out.last().to)
        out.zipWithNext { a, b -> assertEquals("without a gap", a.to, b.from) }
        assertTrue(share(Extras.roads(main, net, emptyList()) { _, _ -> true }, Extras.CITY) > 0.9)
        assertTrue(share(Extras.roads(along("residential", "minor", "service", "unclassified"), net, emptyList()) { _, _ -> false }, Extras.SMALL) > 0.8)
    }

    @Test fun whereNoRoadIsNear_orAtAPrivatePlace_nothingIsSaid() {
        val main = along("primary", "trunk")
        val none = Extras.roads(main, RoadNet(0.0, 0.0, emptyList(), emptyList()), emptyList()) { _, _ -> true }
        assertEquals("not even the city", 1.0, share(none, Extras.UNKNOWN), 0.0)
        val r = main.data.route
        val home = Zone(r.lat[0], r.lon[0], 300.0)
        val out = Extras.roads(main, net, listOf(home)) { _, _ -> false }
        assertEquals(Extras.UNKNOWN, out.first().v); assertTrue(out.first().m in 200.0..450.0); assertTrue(share(out, Extras.HIGHWAY) > 0.5)
    }

    @Test fun squaresWithAPrivatePlace_areNotAskedFor() {
        val lat = TileKey.lat(key.y + 0.5); val lon = TileKey.lon(key.x + 0.5)
        assertTrue(Extras.isPrivate(key, listOf(Zone(lat, lon, 100.0)))); assertFalse(Extras.isPrivate(key, emptyList()))
        // In the next square, but its edge reaches over here.
        val edge = TileKey.lon(key.x + 1.0) + 0.001
        assertTrue(Extras.isPrivate(key, listOf(Zone(lat, edge, 300.0)))); assertFalse(Extras.isPrivate(key, listOf(Zone(lat, edge, 50.0))))
        assertFalse(Extras.isPrivate(key, listOf(Zone(lat + 1, lon, 500.0))))
    }

    @Test fun bengaluruToMangaluru_crossesThree_andWhatHasNoNameIsLeftOut() {
        val places = listOf(12.97 to 77.59, 12.90 to 76.90, 13.00 to 76.10, 12.95 to 75.78, 12.84 to 75.40, 12.87 to 74.86)
        val at = places.zipWithNext().flatMap { (a, b) -> (0 until 2000).map { i -> a.first + (b.first - a.first) * i / 2000 to a.second + (b.second - a.second) * i / 2000 } }
        val s = segment(at)
        val spans = Extras.landscapes(s, lands)
        val crossed = Extras.crossed(spans)
        println("LAND " + crossed.joinToString { "${it.name} ${(it.fromM / 1000).toInt()}-${(it.toM / 1000).toInt()}" })
        assertEquals(listOf("Deccan Plateau", "Western Ghats", "Malabar Coast"), crossed.map { it.name })
        crossed.zipWithNext { a, b -> assertTrue(b.fromM >= a.toM) }
        assertTrue("a part without a name is said nothing of", spans.any { it.v == Extras.UNKNOWN && it.m > 5_000 })
        assertTrue("in the sea there is none", Extras.landscapes(segment((0 until 500).map { 2.0 + it / 5000.0 to 60.0 }), lands).all { it.v == Extras.UNKNOWN })
        assertTrue(Extras.long(100_000.0)); assertFalse(Extras.long(99_999.0))
    }

    @Test fun cuttingAndCounting() {
        val a = listOf(Extras.Span(0, 100, "x", 1000.0), Extras.Span(100, 200, "y", 500.0), Extras.Span(200, 300, "x", 300.0))
        assertEquals(listOf(Extras.Span(50, 100, "x", 500.0), Extras.Span(100, 150, "y", 250.0)), Extras.clip(a, 50, 150))
        assertEquals(1300.0, Extras.sums(a).getValue("x"), 0.0); assertTrue(Extras.clip(a, 400, 500).isEmpty()); assertTrue(Extras.clip(a, 100, 100).isEmpty())
        // Left for a moment, or for good.
        assertEquals(1, Extras.crossed(listOf(Extras.Span(0, 1, "x", 9e3), Extras.Span(1, 2, "", 4e3), Extras.Span(2, 3, "x", 9e3))).size)
        assertEquals(2, Extras.crossed(listOf(Extras.Span(0, 1, "x", 9e3), Extras.Span(1, 2, "", 6e3), Extras.Span(2, 3, "x", 9e3))).size)
    }

    @Test fun ofTwoSaved_theBetterOneIsKept() {
        fun s(state: Int = Extras.DONE, version: Int = 1, from: Long = 0, to: Long = 10, again: Long = 0, kind: String = Extras.ROAD) = Saved(kind, state, "", 0, version, from, to, again)
        fun better(a: Saved, b: Saved?) = Extras.better(a, b, 0, 10)
        assertTrue(better(s(), null)); assertTrue(better(s(), s(Extras.WAITING))); assertTrue(better(s(Extras.NOTHING), s(Extras.UNREADABLE)))
        assertFalse("never emptied by one that waits", better(s(Extras.WAITING), s())); assertFalse(better(s(), s()))
        assertTrue("one of the whole drive", better(s(), s(to = 5))); assertFalse(better(s(to = 5), s()))
        assertTrue(better(s(version = 2), s())); assertFalse(better(s(version = 0), s()))
        assertTrue("the final one", better(s(), s(again = 9))); assertFalse(better(s(again = 9), s()))
        assertTrue(s(from = -5, to = 20).fits(0, 10)); assertFalse("measured, so exactly", s(from = -5, to = 20, kind = Extras.WILD).fits(0, 10))
    }

    @Test fun whatIsWrittenDown_isReadTheSame() {
        val spans = listOf(Extras.Span(1, 2, "Deccan \"Plateau\" ಹೆಜ್ಜೆ", 0.1 + 0.2))
        assertEquals(spans, ExtraForm.spans(ExtraForm.spansJson(spans)))
        assertTrue(runCatching { ExtraForm.check(Extras.ROAD, "{not json") }.isFailure)
    }

    @Test fun faultCodes_haveTheirMeaning_andUnknownOnesAreNotGuessed() {
        assertTrue(codes.size > 9_000)
        for ((code, word) in listOf("P0300" to "misfir", "P0420" to "catalytic", "P0171" to "fuel", "P0128" to "coolant", "P0562" to "battery", "P0299" to "turbo", "P0401" to "exhaust")) {
            val m = codes.of(code)
            assertNotNull(code, m); assertTrue("$code: ${m!!.title} / ${m.plain}", word in (m.title + " " + m.plain).lowercase())
        }
        assertEquals(codes.of("P0420")!!.title, codes.of(" p0420-00 ")!!.title)
        for (c in listOf("P1234", "P3000", "", "P", "XYZ", "P04", "U3999")) assertNull(c, codes.of(c))
        assertTrue(FaultCodes.ofMaker("P1234")); assertTrue(FaultCodes.ofMaker("B1234")); assertTrue(FaultCodes.ofMaker("C2100")); assertFalse(FaultCodes.ofMaker("P0420")); assertFalse(FaultCodes.ofMaker("P2100")); assertFalse(FaultCodes.ofMaker("P")); assertFalse(FaultCodes.ofMaker(""))
    }
}
