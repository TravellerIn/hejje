package com.canis.hejje.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.canis.hejje.domain.DriveLight
import com.canis.hejje.domain.LandCover
import com.canis.hejje.domain.Season
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.time.LocalDate

/**
 * Land cover and greenness tiles from NASA's GIBS (free, no key), kept on the phone. Only tile numbers
 * (areas some 150 km across, or larger) and the 16 days are requested: no position or route leaves the phone.
 */
class LandTiles(private val http: OkHttpClient, private val dir: File, private val base: String = GIBS, private val maxBytes: Long = 60L * 1024 * 1024) {
    /**
     * The land around a drive: a wide picture over all of [light], and a sharper one over the drive itself
     * when that shows more. Null when the kind of land cannot be had; the map then keeps the usual season.
     */
    suspend fun around(drive: DriveLight.Box, light: DriveLight.Box, time: Long): List<LandCover.Picture>? =
        runCatching { ground(drive, light, time).cuts.map(LandCover::picture) }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it else null }

    /** [final]: it shows the drive's own 16 days; false while those are not published yet. */
    class Ground(val cuts: List<LandCover.Cut>, val final: Boolean, /** The greenness could not be asked for: it may be there. */ val failed: Boolean)

    /** What [around] is drawn from, to be kept with the trip. Throws when it cannot be had now. */
    suspend fun ground(drive: DriveLight.Box, light: DriveLight.Box, time: Long): Ground = withContext(Dispatchers.IO) {
        val usual = Season.green((drive.south + drive.north) / 2, time)
        val wide = LandCover.area(light, WIDE)
        val near = LandCover.area(drive, NEAR).takeIf { it.z > wide.z }
        val out = listOfNotNull(draw(light, wide, time, usual, false), near?.let { draw(drive, it, time, usual, true) })
        trim()
        Ground(out.map { it.cut }, out.all { it.own }, out.any { it.failed })
    }

    /**
     * What grows at each place of a drive in the year of [time], by lat and lon: null for places of which
     * nothing is known, and for those within a dot (600 m) of a town. Null when it cannot be had.
     */
    suspend fun kinds(places: List<Pair<Double, Double>>, time: Long): ((Double, Double) -> LandCover.Kind?)? =
        runCatching { land(places, time).let { land -> { lat: Double, lon: Double -> land.at(lat, lon) } } }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it else null }

    /** The kinds of land around the places asked for. */
    class Land(private val dot: (Int, Int) -> LandCover.Kind?) {
        /** Null within a dot (600 m) of a town: what grows there is not wild. */
        fun at(lat: Double, lon: Double): LandCover.Kind? {
            val (x, y) = LandCover.dot(lat, lon, LandCover.MAX_ZOOM)
            return if ((-1..1).any { dx -> (-1..1).any { dy -> dot(x + dx, y + dy) == LandCover.Kind.TOWN } }) null else dot(x, y)
        }
        fun town(lat: Double, lon: Double) = LandCover.dot(lat, lon, LandCover.MAX_ZOOM).let { (x, y) -> dot(x, y) == LandCover.Kind.TOWN }
    }

    /** As [kinds]. Throws when it cannot be had now. */
    suspend fun land(places: List<Pair<Double, Double>>, time: Long): Land = withContext(Dispatchers.IO) {
        val z = LandCover.MAX_ZOOM
        val n = LandCover.TILE
        val day = LocalDate.of(LandCover.year(time), 1, 1)
        val tiles = places.map { (lat, lon) -> LandCover.dot(lat, lon, z).let { (x, y) -> x / n to y / n } }.toSet().associateWith { (x, y) ->
            // NASA has a tile for every place, the sea too: none means that it cannot be had, not that nothing grows there.
            tile(TYPES, day, 8, z, x, y) ?: throw IOException("No land cover")
        }
        Land { x, y -> tiles[x / n to y / n]?.let { LandCover.kind(it[y % n * n + x % n]) } }
    }

    private class Drawn(val cut: LandCover.Cut, val own: Boolean, val failed: Boolean)

    private suspend fun draw(box: DriveLight.Box, a: LandCover.Area, time: Long, usual: Double, soft: Boolean): Drawn {
        val types = pixels(TYPES, LocalDate.of(LandCover.year(time), 1, 1), 8, a) ?: throw IOException("No land cover")
        // The drive's own 16 days, or the newest ones already published before them.
        val days = LandCover.periods(time)
        var failed = false
        val green = days.firstNotNullOfOrNull { day ->
            try { pixels(GREEN, day, 9, a)?.let { day to it } } catch (_: IOException) { failed = true; null }
        }
        return LandCover.cut(box, a, types, green?.second, usual, soft).let { Drawn(it, green?.first == days.first(), failed) }
    }

    /** All pixels of the tiles of [a] as one picture, or null when that day is not published. */
    private suspend fun pixels(layer: String, day: LocalDate, set: Int, a: LandCover.Area): IntArray? = coroutineScope {
        // One first: a day that does not exist is asked for once, not for every tile.
        val first = tile(layer, day, set, a.z, a.x0, a.y0) ?: return@coroutineScope null
        val few = Semaphore(4)
        val rest = (1 until a.count).map { i -> async { few.withPermit { tile(layer, day, set, a.z, a.x0 + i % a.across, a.y0 + i / a.across) } } }.awaitAll()
        val n = LandCover.TILE
        val out = IntArray(a.count * n * n)
        (listOf(first) + rest).forEachIndexed { i, dots ->
            if (dots == null) throw IOException("$layer: a part is missing")
            for (row in 0 until n) dots.copyInto(out, (i / a.across * n + row) * a.across * n + i % a.across * n, row * n, (row + 1) * n)
        }
        out
    }

    /** The dots of a tile, row by row; null when NASA does not have that day. Only what is a picture is kept, and only that is taken from what was. */
    private fun tile(layer: String, day: LocalDate, set: Int, z: Int, x: Int, y: Int): IntArray? {
        val f = File(dir, "$layer-$day-$z-$x-$y.png")
        if (f.exists()) {
            dots(f.readBytes())?.let { f.setLastModified(System.currentTimeMillis()); return it }
            f.delete()
        }
        val url = "$base/$layer/default/$day/GoogleMapsCompatible_Level$set/$z/$y/$x.png"
        val bytes = http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (r.code == 404 || r.code == 400) return null
            if (!r.isSuccessful) throw IOException("$layer: HTTP ${r.code}")
            r.body?.bytes() ?: ByteArray(0)
        }
        val dots = dots(bytes) ?: throw IOException("$layer: not a picture")
        dir.mkdirs()
        val tmp = File.createTempFile("land", ".tmp", dir)
        tmp.writeBytes(bytes)
        tmp.renameTo(f)
        return dots
    }

    private fun dots(bytes: ByteArray): IntArray? {
        val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, exact) ?: return null
        val n = LandCover.TILE
        return (if (b.width == n && b.height == n) IntArray(n * n).also { b.getPixels(it, 0, n, 0, 0, n, n) } else null).also { b.recycle() }
    }

    private fun trim() {
        val files = dir.listFiles()?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (f in files) { if (total <= maxBytes) return; total -= f.length(); f.delete() }
    }

    fun clear() { dir.listFiles()?.forEach { it.delete() } }

    private val exact = BitmapFactory.Options().apply { inScaled = false; inPreferredConfig = Bitmap.Config.ARGB_8888; inPremultiplied = true }

    private companion object {
        const val GIBS = "https://gibs.earthdata.nasa.gov/wmts/epsg3857/best"
        const val TYPES = "MODIS_Combined_L3_IGBP_Land_Cover_Type_Annual"
        const val GREEN = "MODIS_Terra_L3_NDVI_16Day"
        const val WIDE = 9
        const val NEAR = 12
    }
}
