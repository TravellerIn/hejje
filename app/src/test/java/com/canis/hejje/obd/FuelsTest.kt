package com.canis.hejje.obd

import com.canis.hejje.domain.DriveSim
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The same half hour in cars of every fuel, with what each of them reports. What cannot be told is not shown. */
class FuelsTest {
    private val n = Float.NaN
    private val drive = DriveSim(1_700_000_000_000L).run { drive(60, 14f).drive(5, 0f, accel = 3f).idle(120).drive(900, 14f).drive(5, 0f, accel = 3f).idle(60).drive(600, 14f); points to segment() }

    private fun stats(fuel: FuelType, cc: Int = 1500, of: (kmh: Float, i: Int) -> ObdSample): ObdStats? {
        val s = drive.second; val p = s.data.profile
        val o = drive.first.mapIndexed { i, x -> of(x.speed * 3.6f, i).copy(t = x.t, elapsedNs = x.t * 1_000_000) }
        val track = ObdTrack.build(o, s.start, p.stepMs, p.size, fuel, cc, null) ?: return null
        return ObdStats.compute(listOf(com.canis.hejje.domain.Segment(s.start, s.end, s.data.let { d -> com.canis.hejje.domain.SegmentData(d.route, d.profile, d.events, d.baro, track) })))
    }
    private fun sample(speed: Float = n, rpm: Float = n, load: Float = n, maf: Float = n, map: Float = n, iat: Float = n, rate: Float = n) = ObdSample(0, 0, speed, rpm, 85f, load, n, maf, map, iat, rate, n, 13.9f)
    private fun rpm(kmh: Float) = if (kmh < 1) 800f else 1000f + kmh * 25

    @Test fun petrol_withAnAirFlowSensor_andWithout() {
        val maf = stats(FuelType.PETROL) { v, _ -> sample(v, rpm(v), 40f, maf = if (v < 1) 2.2f else 11f) }!!
        assertEquals("L", maf.fuelUnit); assertTrue("${maf.economy} km/L", maf.economy!! in 10f..18f); assertTrue(maf.idleFuel!! in 0.01f..0.1f)
        val speedDensity = stats(FuelType.PETROL) { v, _ -> sample(v, rpm(v), 40f, map = if (v < 1) 32f else 45f, iat = 40f) }!!
        assertTrue("${speedDensity.economy} km/L", speedDensity.economy!! in 8f..25f)
        assertNull("the engine's size is needed for it", stats(FuelType.PETROL, cc = 0) { v, _ -> sample(v, rpm(v), 40f, map = 45f, iat = 40f) }!!.fuel)
    }

    @Test fun diesel_burnsLean_moreSoAtLightLoad() {
        val light = stats(FuelType.DIESEL) { v, _ -> sample(v, rpm(v), 25f, maf = 24f) }!!
        val heavy = stats(FuelType.DIESEL) { v, _ -> sample(v, rpm(v), 80f, maf = 24f) }!!
        val petrol = stats(FuelType.PETROL) { v, _ -> sample(v, rpm(v), 25f, maf = 24f) }!!
        assertTrue("${light.economy} > ${heavy.economy} > ${petrol.economy}", light.economy!! > heavy.economy!! && heavy.economy!! > petrol.economy!!)
        val own = stats(FuelType.DIESEL) { v, _ -> sample(v, rpm(v), 25f, maf = 24f, rate = 3f) }!!
        assertEquals("the car's own figure comes first", 3f * (drive.second.end - drive.second.start) / 3_600_000f, own.fuel!!, 0.05f)
    }

    @Test fun cng_isCountedInKilograms_andTheCarsLitresAreNotTakenForThem() {
        val a = stats(FuelType.CNG) { v, _ -> sample(v, rpm(v), 40f, maf = 11f) }!!
        val b = stats(FuelType.CNG) { v, _ -> sample(v, rpm(v), 40f, maf = 11f, rate = 9f) }!!
        assertEquals("kg", a.fuelUnit); assertEquals(a.fuel!!, b.fuel!!, 0f); assertTrue("${a.economy} km/kg", a.economy!! in 14f..35f)
        assertNull("only litres are reported: nothing to say in kg", stats(FuelType.CNG) { v, _ -> sample(v, rpm(v), 40f, rate = 9f) }!!.fuel)
    }

    @Test fun hybrid_drivesWithItsEngineOff_andThatDistanceCounts() {
        fun off(i: Int) = i % 200 < 100
        val s = stats(FuelType.PETROL) { v, i -> if (off(i)) sample(v, 0f, 0f, maf = 0f) else sample(v, rpm(v), 40f, maf = 11f) }!!
        val always = stats(FuelType.PETROL) { v, _ -> sample(v, rpm(v), 40f, maf = 11f) }!!
        assertTrue("${s.economy} and ${always.economy}", s.economy!! / always.economy!! in 1.7f..2.4f)
        assertTrue("an engine that is off does not idle", s.idleMs!! < always.idleMs!!)
    }

    @Test fun electric_andWhateverItIsSetTo_hasNoFuelFigures() {
        for (f in FuelType.entries) {
            val silent = stats(f) { v, _ -> sample(v) }!!
            assertNull("$f", silent.fuel); assertNull(silent.economy); assertNull(silent.idleFuel); assertNull(silent.idleMs)
            val zero = stats(f) { v, _ -> sample(v, 0f, maf = 0f) }!!
            assertNull("$f, an rpm of 0 all along", zero.fuel); assertNull(zero.economy)
        }
    }

    @Test fun lpgAndOthers_haveNoFuelFigures_butAllTheRest() {
        val s = stats(FuelType.OTHER) { v, _ -> sample(v, rpm(v), 40f, maf = 11f, map = 45f, iat = 40f, rate = 6f) }!!
        assertNull(s.fuel); assertNull(s.economy); assertNull(s.idleFuel); assertTrue(s.fuelSeries.all { it.isNaN() }); assertEquals(0.0, s.sums.fuel, 0.0); assertEquals(0.0, s.sums.economyM, 0.0)
        assertNotNull(s.rpmAvg); assertTrue(s.idleMs!! > 100_000); assertNotNull(s.coolantMax)
    }

    private fun part(fuel: FuelType) = drive.second.let { s ->
        val p = s.data.profile
        val o = drive.first.map { x -> sample(x.speed * 3.6f, rpm(x.speed * 3.6f), 40f, maf = 11f).copy(t = x.t, elapsedNs = x.t * 1_000_000) }
        com.canis.hejje.domain.Segment(s.start, s.end, s.data.copy(obd = ObdTrack.build(o, s.start, p.stepMs, p.size, fuel, 1500, null)))
    }

    @Test fun fuelChangedBetweenTwoPartsOfATrip_litresAndKilogramsAreNotAdded() {
        val both = ObdStats.compute(listOf(part(FuelType.PETROL), part(FuelType.CNG)))!!
        assertNull(both.fuel); assertNull(both.economy); assertNull(both.idleFuel); assertEquals(0.0, both.sums.fuel, 0.0); assertEquals(0.0, both.sums.economyFuel, 0.0)
        assertTrue(both.fuelSeries.all { it.isNaN() }); assertNotNull(both.rpmAvg)
        val one = ObdStats.compute(listOf(part(FuelType.OTHER), part(FuelType.CNG)))!!
        assertEquals("the unit of the part that has a figure", "kg", one.fuelUnit); assertNotNull(one.fuel)
    }

    @Test fun fuelChangedInTheGarage_olderDrivesKeepTheirUnit() {
        val s = com.canis.hejje.data.SettingsData(obdEnabled = true).withFuel(1, FuelType.CNG, 1_000).withFuel(1, FuelType.CNG, 1_500).withFuel(1, FuelType.PETROL, 2_000)
        assertEquals(listOf("L", "kg", "L", "L"), listOf(s.fuelUnit(1, 500), s.fuelUnit(1, 1_000), s.fuelUnit(1, 2_000), s.fuelUnit(1)))
        assertEquals(2, s.vehicle(1).fuelBefore.size)
    }

    @Test fun theSavedPlaceOfEachFuel_neverChanges() = assertEquals(listOf("PETROL", "DIESEL", "CNG", "OTHER"), FuelType.entries.map { it.name })

    @Test fun nonsenseFromAnAdapter_neverBecomesAFigure() {
        for (bad in listOf(Float.NaN, 0f)) for (f in FuelType.entries) stats(f) { v, i -> sample(v, if (i % 7 == 0) bad else rpm(v), if (i % 5 == 0) bad else 40f, maf = if (i % 3 == 0) bad else 11f) }?.let { s ->
            listOfNotNull(s.fuel, s.economy, s.idleFuel, s.rpmAvg).forEach { assertTrue("$f $it", it.isFinite() && it >= 0) }
        }
    }
}
