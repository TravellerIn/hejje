package com.canis.hejje.ui.map

import androidx.compose.ui.graphics.Color
import com.canis.hejje.domain.DriveLight
import com.canis.hejje.domain.Geo
import com.canis.hejje.domain.Route
import com.canis.hejje.obd.FuelScale
import com.canis.hejje.ui.theme.DarkPalette
import com.canis.hejje.ui.theme.LightPalette
import com.canis.hejje.ui.theme.Palette

/** One unbroken piece of route to draw. [v] is the speed at each point, m/s. */
class MapRoute(
    val lat: DoubleArray, val lon: DoubleArray, val v: FloatArray,
    /** Fuel economy around each point, km per unit of fuel (NaN unknown); null when the trip has none. */
    val fuel: FloatArray? = null,
    /** The fuel colours' ends. */
    val fuelScale: FuelScale = FuelScale.FIXED,
    /** When each point was passed (epoch ms), for the light of the drive. */
    val time: LongArray? = null,
    /** Which points were passed in the dark; null when the map has no light of its own. */
    val dark: BooleanArray? = null,
    /** The day or night of the drive it belongs to ([DriveLight.Scene.parts], from 1); 0 when it has none. */
    val part: Int = 0,
) {
    val size: Int get() = lat.size

    /** Position along the line (0..1) of every point, by distance. */
    val fractions: FloatArray by lazy {
        val d = DoubleArray(size)
        for (i in 1 until size) d[i] = d[i - 1] + Geo.distance(lat[i - 1], lon[i - 1], lat[i], lon[i])
        val total = d.lastOrNull()?.takeIf { it > 0 } ?: 1.0
        FloatArray(size) { (d[it] / total).toFloat() }
    }

    companion object {
        fun of(route: Route) = MapRoute(route.lat, route.lon, route.v)

        /** With [economy] per profile window of [stepMs] (the route's times are seconds from the segment's start). */
        fun of(route: Route, economy: FloatArray?, stepMs: Int, scale: FuelScale = FuelScale.FIXED, start: Long? = null) = MapRoute(
            route.lat, route.lon, route.v,
            economy?.let { e -> FloatArray(route.size) { i -> e.getOrElse((route.t[i] * 1000L / stepMs).toInt()) { Float.NaN } } },
            scale, start?.let { s -> LongArray(route.size) { s + route.t[it] * 1000L } },
        )
    }

    /** The colour of point [i]: by fuel economy, by speed, or the plain accent. */
    fun color(theme: Palette, i: Int, bySpeed: Boolean, byFuel: Boolean): Color {
        val palette = at(theme, i)
        return when {
            byFuel && fuel != null -> palette.fuelColor(fuel[i], fuelScale)
            bySpeed -> palette.speedColor(v[i])
            else -> palette.accent
        }
    }

    /** The colours for point [i]: the bright set where the map is dark there: at night, and everywhere in dark mode, which dims the day. */
    fun at(theme: Palette, i: Int): Palette = if (dark == null) theme else if (dark[i] || theme.isDark) DarkPalette else LightPalette
}

/** kind: 0 = start, 1 = end, 2 = stop along the way, 3 = parked car, 4 = probable start of an unrecorded part. */
data class MapMarker(val lat: Double, val lon: Double, val kind: Int)

data class MapCircle(val lat: Double, val lon: Double, val radiusM: Double)
