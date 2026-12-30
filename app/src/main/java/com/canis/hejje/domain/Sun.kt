package com.canis.hejje.domain

/** Where the sun is (NOAA's formulas): elevation and compass azimuth in degrees. Offline. */
object Sun {
    /** The sun's declination (degrees) and the equation of time (minutes). */
    private fun orbit(epochMs: Long): Pair<Double, Double> {
        val jd = epochMs / 86_400_000.0 + 2440587.5
        val t = (jd - 2451545.0) / 36525.0
        val l0 = (280.46646 + t * (36000.76983 + t * 0.0003032)).mod(360.0)
        val m = 357.52911 + t * (35999.05029 - 0.0001537 * t)
        val e = 0.016708634 - t * (0.000042037 + 0.0000001267 * t)
        val c = sin(m) * (1.914602 - t * (0.004817 + 0.000014 * t)) + sin(2 * m) * (0.019993 - 0.000101 * t) + sin(3 * m) * 0.000289
        val lambda = l0 + c - 0.00569 - 0.00478 * sin(125.04 - 1934.136 * t)
        val eps = 23 + (26 + (21.448 - t * (46.815 + t * (0.00059 - t * 0.001813))) / 60) / 60 + 0.00256 * cos(125.04 - 1934.136 * t)
        val decl = asinDeg(sin(eps) * sin(lambda))
        val y = Math.tan(Math.toRadians(eps / 2)).let { it * it }
        val eqTime = 4 * Math.toDegrees(
            y * sin(2 * l0) - 2 * e * sin(m) + 4 * e * y * sin(m) * cos(2 * l0) -
                0.5 * y * y * sin(4 * l0) - 1.25 * e * e * sin(2 * m),
        )
        return Pair(decl, eqTime)
    }

    /**
     * The direction of the sun as a unit vector fixed to the earth. Its dot product with the upward
     * direction of any place, (cos lat cos lon, cos lat sin lon, sin lat), is the sine of the sun's
     * height there.
     */
    fun direction(epochMs: Long): DoubleArray {
        val (decl, eqTime) = orbit(epochMs)
        val lon = (720 - epochMs.mod(86_400_000L) / 60_000.0 - eqTime) / 4
        return doubleArrayOf(cos(decl) * cos(lon), cos(decl) * sin(lon), sin(decl))
    }

    fun position(lat: Double, lon: Double, epochMs: Long): Pair<Double, Double> {
        val (decl, eqTime) = orbit(epochMs)
        val minutes = (epochMs.mod(86_400_000L)) / 60_000.0
        val trueSolar = (minutes + eqTime + 4 * lon).mod(1440.0)
        val hourAngle = trueSolar / 4 - 180
        val zenith = Math.toDegrees(Math.acos((sin(lat) * sin(decl) + cos(lat) * cos(decl) * cos(hourAngle)).coerceIn(-1.0, 1.0)))
        val az = Math.toDegrees(Math.atan2(sin(hourAngle), cos(hourAngle) * sin(lat) - Math.tan(Math.toRadians(decl)) * cos(lat))) + 180
        return Pair(90 - zenith, az.mod(360.0))
    }

    /** Sine and cosine of an angle in degrees. */
    private fun sin(deg: Double) = Math.sin(Math.toRadians(deg))
    private fun cos(deg: Double) = Math.cos(Math.toRadians(deg))
    private fun asinDeg(x: Double) = Math.toDegrees(Math.asin(x))
}
