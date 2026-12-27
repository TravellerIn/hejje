package com.canis.hejje.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.canis.hejje.domain.Segment
import com.canis.hejje.domain.Simplifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.tan

/**
 * Map pictures from openstreetmap.org, as its tile usage policy asks: a name of its own, credit on the map, kept for
 * at least a week, two at a time, and only what is looked at (nothing is fetched ahead).
 */
class Tiles(private val http: OkHttpClient, private val dir: File, private val url: String = "https://tile.openstreetmap.org") {
    private val two = Semaphore(2)

    suspend fun get(z: Int, x: Int, y: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        val f = File(dir, "$z/$x/$y.png")
        fun read() = runCatching { org.jetbrains.skia.Image.makeFromEncoded(f.readBytes()).toComposeImageBitmap() }.getOrNull()
        if (f.exists() && System.currentTimeMillis() - f.lastModified() < KEEP) read()?.let { return@withContext it }
        two.withPermit {
            runCatching {
                http.newCall(Request.Builder().url("$url/$z/$x/$y.png").header("User-Agent", "HejjeDesktop/1.0").build()).execute().use { r ->
                    if (r.isSuccessful) { f.parentFile.mkdirs(); val t = File(f.path + ".part"); t.writeBytes(r.body!!.bytes()); t.renameTo(f) }
                }
            }
        }
        read() // an old one is better than none
    }

    /** The cache keeps to its size: the ones not fetched for longest go. */
    fun tidy() {
        val all = dir.walkTopDown().filter { it.isFile }.toList()
        var size = all.sumOf { it.length() }
        for (f in all.sortedBy { it.lastModified() }) { if (size <= MAX) break; size -= f.length(); f.delete() }
    }

    private companion object { const val KEEP = 14L * 24 * 3600 * 1000; const val MAX = 200L * 1024 * 1024 }
}

/** The world as a square of side 1. */
private fun wx(lon: Double) = (lon + 180) / 360
private fun wy(lat: Double): Double { val r = Math.toRadians(lat.coerceIn(-85.0, 85.0)); return (1 - ln(tan(r) + 1 / cos(r)) / PI) / 2 }

private class Line(val x: DoubleArray, val y: DoubleArray, val v: FloatArray)

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TripMap(segments: List<Segment>, tiles: Tiles?, modifier: Modifier = Modifier) {
    val palette = LocalPalette.current
    val lines = remember(segments) {
        segments.map { s ->
            val r = s.data.route
            val x = DoubleArray(r.size) { wx(r.lon[it]) }
            val y = DoubleArray(r.size) { wy(r.lat[it]) }
            // Finer than can be seen at the closest zoom; the drive itself keeps every point.
            val keep = if (r.size > 3_000) Simplifier.simplify(x, y, 2e-8) else IntArray(r.size) { it }
            Line(DoubleArray(keep.size) { x[keep[it]] }, DoubleArray(keep.size) { y[keep[it]] }, FloatArray(keep.size) { r.v[keep[it]] })
        }.filter { it.x.size > 1 }
    }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var center by remember(segments) { mutableStateOf<Offset2?>(null) }
    var zoom by remember(segments) { mutableStateOf(0.0) }
    fun fit() {
        if (lines.isEmpty() || size.width == 0) return
        val x0 = lines.minOf { it.x.min() }; val x1 = lines.maxOf { it.x.max() }; val y0 = lines.minOf { it.y.min() }; val y1 = lines.maxOf { it.y.max() }
        center = Offset2((x0 + x1) / 2, (y0 + y1) / 2)
        val scale = minOf((size.width * 0.84) / (x1 - x0).coerceAtLeast(1e-7), (size.height * 0.8) / (y1 - y0).coerceAtLeast(1e-7))
        zoom = (ln(scale / 256) / ln(2.0)).coerceIn(1.0, 18.0)
    }
    LaunchedEffect(segments, size) { if (center == null) fit() }
    val images = remember { mutableStateMapOf<Triple<Int, Int, Int>, ImageBitmap>() }
    val scale = 256 * 2.0.pow(zoom)
    val c = center
    fun zoomBy(d: Double, at: Offset = Offset(size.width / 2f, size.height / 2f)) {
        val o = center ?: return
        val dx = at.x - size.width / 2f; val dy = at.y - size.height / 2f
        val z = (zoom + d).coerceIn(1.0, 19.0)
        val s2 = 256 * 2.0.pow(z); val s1 = 256 * 2.0.pow(zoom)
        center = Offset2(o.x + dx / s1 - dx / s2, o.y + dy / s1 - dy / s2)
        zoom = z
    }
    val z = zoom.toInt().coerceIn(1, 19)
    val n = 1 shl z
    val visible = if (c == null || size.width == 0) emptyList() else {
        val x0 = floor((c.x - size.width / 2 / scale) * n).toInt(); val x1 = floor((c.x + size.width / 2 / scale) * n).toInt()
        val y0 = floor((c.y - size.height / 2 / scale) * n).toInt().coerceAtLeast(0); val y1 = floor((c.y + size.height / 2 / scale) * n).toInt().coerceAtMost(n - 1)
        (x0..x1).flatMap { x -> (y0..y1).map { y -> Triple(z, x, y) } }
    }
    if (tiles != null) for (t in visible) androidx.compose.runtime.key(t) {
        LaunchedEffect(t) { if (t !in images) tiles.get(t.first, Math.floorMod(t.second, n), t.third)?.let { if (images.size > 300) images.clear(); images[t] = it } }
    }
    Box(modifier.clipToBounds().background(palette.mapBackground).onSizeChanged { size = it }.semantics { contentDescription = "Map of the drive" }) {
        Canvas(
            Modifier.fillMaxSize()
                .pointerInput(segments) { detectDragGestures { _, d -> center?.let { val s = 256 * 2.0.pow(zoom); center = Offset2(it.x - d.x / s, it.y - d.y / s) } } }
                .pointerInput(segments) { detectTapGestures(onDoubleTap = { zoomBy(1.0, it) }) }
                .onPointerEvent(PointerEventType.Scroll) { e -> val ch = e.changes.first(); zoomBy(-ch.scrollDelta.y * 0.25, ch.position) },
        ) {
            if (c == null) return@Canvas
            fun px(x: Double, y: Double) = Offset(((x - c.x) * scale + this.size.width / 2).toFloat(), ((y - c.y) * scale + this.size.height / 2).toFloat())
            if (tiles != null) {
                val side = scale / n
                val filter = if (palette.isDark) NIGHT else SOFT
                for (t in visible) images[t]?.let { img ->
                    val o = px(t.second.toDouble() / n, t.third.toDouble() / n)
                    drawImage(img, dstOffset = IntOffset(floor(o.x).toInt(), floor(o.y).toInt()), dstSize = IntSize(side.toInt() + 2, side.toInt() + 2), colorFilter = filter)
                }
            }
            drawRoute(lines, palette, ::px)
        }
        Column(Modifier.align(Alignment.BottomEnd).padding(8.dp)) {
            FilledTonalIconButton({ zoomBy(1.0) }, Modifier.semantics { contentDescription = "Zoom in" }) { Text("+") }
            FilledTonalIconButton({ zoomBy(-1.0) }, Modifier.semantics { contentDescription = "Zoom out" }) { Text("−") }
            FilledTonalIconButton({ fit() }, Modifier.semantics { contentDescription = "Show the whole drive" }) { Text("⤢") }
        }
        Text(
            if (tiles != null) "© OpenStreetMap contributors" else "Map pictures are off",
            Modifier.align(Alignment.BottomStart).padding(8.dp).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)).padding(horizontal = 8.dp),
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

private class Offset2(val x: Double, val y: Double)

private fun DrawScope.drawRoute(lines: List<Line>, palette: Palette, px: (Double, Double) -> Offset) {
    val round = Stroke(4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    for (l in lines) {
        val path = Path().apply { for (i in l.x.indices) px(l.x[i], l.y[i]).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } }
        drawPath(path, palette.routeCasing, style = Stroke(7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        // One path for each run of much the same speed.
        var from = 0
        while (from < l.x.size - 1) {
            val band = (l.v[from] * 3.6f / 10).toInt()
            var to = from + 1
            while (to < l.x.size - 1 && (l.v[to] * 3.6f / 10).toInt() == band) to++
            drawPath(Path().apply { for (i in from..to) px(l.x[i], l.y[i]).let { if (i == from) moveTo(it.x, it.y) else lineTo(it.x, it.y) } }, palette.speedColor(band * 10 / 3.6f), style = round)
            from = to
        }
    }
    val a = lines.firstOrNull() ?: return
    val b = lines.last()
    for ((p, color) in listOf(px(a.x.first(), a.y.first()) to Color(0xFF2E9E5B), px(b.x.last(), b.y.last()) to Color(0xFFD03F3F))) {
        drawCircle(palette.routeCasing, 8.dp.toPx(), p); drawCircle(color, 5.5.dp.toPx(), p)
    }
}

private val SOFT = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0.55f) })
/** Turned over and dimmed: light streets on dark ground. */
private val NIGHT = ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(-0.25f, -0.35f, -0.15f, 0f, 205f, -0.25f, -0.35f, -0.15f, 0f, 208f, -0.25f, -0.35f, -0.15f, 0f, 212f, 0f, 0f, 0f, 1f, 0f)))
