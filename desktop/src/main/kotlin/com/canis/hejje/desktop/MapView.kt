package com.canis.hejje.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.LocalDensity
import com.canis.hejje.ui.components.ScreenPadding
import com.canis.hejje.ui.insights.ROAD_DP
import com.canis.hejje.ui.insights.roadColor
import com.canis.hejje.ui.map.Flags
import com.canis.hejje.ui.map.MapButton
import com.canis.hejje.ui.map.MapCentre
import com.canis.hejje.ui.map.MapCircle
import com.canis.hejje.ui.map.MapEdge
import com.canis.hejje.ui.map.MapFrame
import com.canis.hejje.ui.map.MapMarker
import com.canis.hejje.ui.map.MapRoute
import com.canis.hejje.ui.theme.LocalPalette
import com.canis.hejje.ui.theme.LocalReduceMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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

/** The map pictures to use; null: off. */
val LocalTiles = staticCompositionLocalOf<Tiles?> { null }

/** The world as a square of side 1. */
private fun wx(lon: Double) = (lon + 180) / 360
private fun wy(lat: Double): Double { val r = Math.toRadians(lat.coerceIn(-85.0, 85.0)); return (1 - ln(tan(r) + 1 / cos(r)) / PI) / 2 }
private fun lonOf(x: Double) = x * 360 - 180
private fun latOf(y: Double) = Math.toDegrees(kotlin.math.atan(kotlin.math.sinh(PI * (1 - 2 * y))))

/** A line ready to be drawn: [runs] are its pieces of one colour. */
private class Line(val x: DoubleArray, val y: DoubleArray, val runs: List<Run>, val width: Float, val casing: Boolean)
private class Run(val from: Int, val to: Int, val color: Color)
private data class View(val x: Double, val y: Double, val zoom: Double)

private fun line(r: MapRoute, width: Float, casing: Boolean, band: (Int) -> Int, color: (Int) -> Color): Line? {
    if (r.size < 2) return null
    val x = DoubleArray(r.size) { wx(r.lon[it]) }
    val y = DoubleArray(r.size) { wy(r.lat[it]) }
    // Finer than can be seen at the closest zoom; the drive itself keeps every point.
    val keep = if (r.size > 3_000) Simplifier.simplify(x, y, 2e-8) else IntArray(r.size) { it }
    val runs = ArrayList<Run>()
    var from = 0
    while (from < keep.size - 1) {
        val b = band(keep[from])
        var to = from + 1
        while (to < keep.size - 1 && band(keep[to]) == b) to++
        runs += Run(from, to, color(keep[from])); from = to
    }
    return Line(DoubleArray(keep.size) { x[keep[it]] }, DoubleArray(keep.size) { y[keep[it]] }, runs, width, casing)
}

/** The drive on a map, as on the Android app's trip page and in its place editor. */
@Composable
fun TripMap(
    routes: List<MapRoute>, modifier: Modifier = Modifier, bySpeed: Boolean = true, byFuel: Boolean = false, markers: List<MapMarker> = emptyList(),
    highlight: Pair<Double, Double>? = null, description: String = "", focus: List<Pair<Double, Double>>? = null, frame: MapFrame? = null, centre: MapCentre = remember { MapCentre() },
    /** Without a route: what to look at first. */
    center: Pair<Double, Double>? = null, circles: List<MapCircle> = emptyList(), onCenterChanged: ((Double, Double) -> Unit)? = null,
) {
    val palette = LocalPalette.current
    val lines = remember(routes, bySpeed, byFuel, palette.isDark) {
        routes.mapNotNull { r ->
            line(r, 4.5f, true, { i -> if (byFuel && r.fuel != null) r.fuel[i].let { if (it.isNaN()) -1 else it.toInt() } else if (bySpeed) (r.v[i] * 3.6f / 6).toInt() else 0 }) { r.color(palette, it, bySpeed, byFuel) }
        }
    }
    Ground(lines, routes, modifier, markers, highlight, description, focus, frame, centre, center, circles, onCenterChanged, null)
}

/** The lines and what lies on them, over the map pictures. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Ground(
    lines: List<Line>, routes: Any, modifier: Modifier, markers: List<MapMarker>, highlight: Pair<Double, Double>?, description: String, focus: List<Pair<Double, Double>>?, frame: MapFrame?,
    centre: MapCentre, start: Pair<Double, Double>?, circles: List<MapCircle>, onCenter: ((Double, Double) -> Unit)?, onTap: ((lat: Double, lon: Double, reachM: Double) -> Unit)?,
) {
    val palette = LocalPalette.current
    val tiles = LocalTiles.current
    val density = LocalDensity.current
    val keys = LocalKeys.current
    val still = LocalReduceMotion.current
    val scope = rememberCoroutineScope()
    var size by remember { mutableStateOf(IntSize.Zero) }
    // Another drive starts anew; the same one worked out again (a new tag, another colour) stays where it is.
    var view by remember(start) { mutableStateOf<View?>(null) }
    var moving by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val told by rememberUpdatedState(onCenter)
    val tapped by rememberUpdatedState(onTap)
    val cover by rememberUpdatedState(with(density) { (frame?.cover ?: 0.dp).toPx() })
    val top by rememberUpdatedState(with(density) { (frame?.top ?: 0.dp).toPx() })

    /** The colour and its scale lie along the bottom of a trip's map. */
    val legend = with(density) { if (frame != null) 48.dp.toPx() else 0f }

    fun scaleOf(zoom: Double) = 256.0 * density.density * 2.0.pow(zoom)
    fun fit(x: DoubleArray, y: DoubleArray, most: Double): View? {
        if (x.isEmpty() || size.width == 0) return null
        val x0 = x.min(); val x1 = x.max(); val y0 = y.min(); val y1 = y.max()
        val high = (size.height - cover - top - legend).coerceAtLeast(size.height * 0.2f)
        val scale = minOf(size.width * 0.78 / (x1 - x0).coerceAtLeast(1e-7), high * 0.68 / (y1 - y0).coerceAtLeast(1e-7))
        val zoom = (ln(scale / scaleOf(0.0)) / ln(2.0)).coerceIn(1.0, most)
        // Below the buttons at the top; the sheet takes as much off the bottom as the map has moved up.
        return View((x0 + x1) / 2, (y0 + y1) / 2 - (top - legend) / 2 / scaleOf(zoom), zoom)
    }
    fun whole(): View? = start?.let { (lat, lon) -> View(wx(lon), wy(lat), 14.5) }
        ?: fit(DoubleArray(lines.size * 2) { i -> lines[i / 2].x.let { if (i % 2 == 0) it.min() else it.max() } }, DoubleArray(lines.size * 2) { i -> lines[i / 2].y.let { if (i % 2 == 0) it.min() else it.max() } }, 17.0)
    fun go(to: View?) {
        if (to == null) return
        moving?.cancel()
        val from = view
        if (from == null || still) { view = to; return }
        moving = scope.launch {
            animate(0f, 1f, animationSpec = tween(420, easing = FastOutSlowInEasing)) { k, _ -> view = View(from.x + (to.x - from.x) * k, from.y + (to.y - from.y) * k, from.zoom + (to.zoom - from.zoom) * k) }
        }
    }
    fun moved(to: View) { moving?.cancel(); view = to; centre.moved = true; told?.invoke(latOf(to.y), lonOf(to.x)) }
    fun zoomBy(d: Double, at: Offset = Offset(size.width / 2f, size.height / 2f)) {
        val v = view ?: return
        val z = (v.zoom + d).coerceIn(1.0, 19.0)
        val dx = at.x - size.width / 2f; val dy = at.y - size.height / 2f
        moved(View(v.x + dx / scaleOf(v.zoom) - dx / scaleOf(z), v.y + dy / scaleOf(v.zoom) - dy / scaleOf(z), z))
    }
    LaunchedEffect(size, lines.isEmpty(), start) { if (view == null || !centre.moved) whole()?.let { view = it } }
    // The sheet came to rest somewhere else: the drive stays in the middle of what one sees.
    LaunchedEffect(cover) { if (!centre.moved && view != null) go(whole()) }
    LaunchedEffect(centre.asked) { if (centre.asked > 0) go(whole()) }
    LaunchedEffect(focus) {
        val f = focus ?: return@LaunchedEffect
        go(fit(DoubleArray(f.size) { wx(f[it].second) }, DoubleArray(f.size) { wy(f[it].first) }, if (f.size == 1) 15.5 else 17.0)); centre.moved = true
    }
    DisposableEffect(keys) {
        val mine: (Double) -> Unit = { zoomBy(it) }
        keys.zoom = mine
        onDispose { if (keys.zoom === mine) keys.zoom = {} }
    }

    val v = view
    val images = remember { mutableStateMapOf<Triple<Int, Int, Int>, ImageBitmap>() }
    val z = (v?.zoom ?: 1.0).toInt().coerceIn(1, 19)
    val n = 1 shl z
    val scale = scaleOf(v?.zoom ?: 1.0)
    val visible = if (v == null || size.width == 0) emptyList() else {
        val x0 = floor((v.x - size.width / 2 / scale) * n).toInt(); val x1 = floor((v.x + size.width / 2 / scale) * n).toInt()
        val y0 = floor((v.y - size.height / 2 / scale) * n).toInt().coerceAtLeast(0); val y1 = floor((v.y + size.height / 2 / scale) * n).toInt().coerceAtMost(n - 1)
        (x0..x1).flatMap { x -> (y0..y1).map { y -> Triple(z, x, y) } }
    }
    if (tiles != null) for (t in visible) androidx.compose.runtime.key(t) {
        LaunchedEffect(t) {
            if (t in images) return@LaunchedEffect
            // Passed by on the way somewhere else: not asked for.
            delay(80)
            tiles.get(t.first, Math.floorMod(t.second, n), t.third)?.let { if (images.size > 300) images.clear(); images[t] = it }
        }
    }
    Box(modifier.clipToBounds().background(palette.mapBackground).onSizeChanged { size = it }.semantics { contentDescription = description }) {
        Canvas(
            Modifier.fillMaxSize()
                .pointerInput(start) { detectDragGestures { _, d -> view?.let { val s = scaleOf(it.zoom); moved(View(it.x - d.x / s, it.y - d.y / s, it.zoom)) } } }
                .pointerInput(onTap != null) {
                    detectTapGestures(onDoubleTap = { zoomBy(1.0, it) }, onTap = if (onTap == null) null else { at ->
                        view?.let { w ->
                            val s = scaleOf(w.zoom)
                            val lat = latOf(w.y + (at.y - size.height / 2f) / s)
                            tapped?.invoke(lat, lonOf(w.x + (at.x - size.width / 2f) / s), 18.dp.toPx() / s * 40_075_000 * cos(Math.toRadians(lat)))
                        }
                    })
                }
                .onPointerEvent(PointerEventType.Scroll) { e -> val ch = e.changes.first(); zoomBy(-ch.scrollDelta.y * 0.25, ch.position); ch.consume() },
        ) {
            if (v == null) return@Canvas
            fun px(x: Double, y: Double) = Offset(((x - v.x) * scale + this.size.width / 2).toFloat(), ((y - v.y) * scale + this.size.height / 2).toFloat())
            if (tiles != null) {
                val side = scale / n
                for (t in visible) images[t]?.let { img ->
                    val o = px(t.second.toDouble() / n, t.third.toDouble() / n)
                    drawImage(img, dstOffset = IntOffset(floor(o.x).toInt(), floor(o.y).toInt()), dstSize = IntSize(side.toInt() + 2, side.toInt() + 2), colorFilter = if (palette.isDark) NIGHT else SOFT)
                }
            }
            for (c in circles) {
                val at = px(wx(c.lon), wy(c.lat)); val r = (c.radiusM / (40_075_000 * cos(Math.toRadians(c.lat))) * scale).toFloat()
                drawCircle(palette.accent.copy(alpha = 0.16f), r, at); drawCircle(palette.accent, r, at, style = Stroke(2.dp.toPx()))
            }
            for (l in lines) {
                fun path(from: Int, to: Int) = Path().apply { for (i in from..to) px(l.x[i], l.y[i]).let { if (i == from) moveTo(it.x, it.y) else lineTo(it.x, it.y) } }
                if (l.casing) drawPath(path(0, l.x.size - 1), palette.routeCasing, style = Stroke((l.width + 3).dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                for (r in l.runs) drawPath(path(r.from, r.to), r.color, style = Stroke(l.width.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            fun at(m: MapMarker) = px(wx(m.lon), wy(m.lat))
            for (m in markers) if (m.kind == 2) { drawCircle(palette.routeCasing, 6.dp.toPx(), at(m)); drawCircle(palette.accent, 4.dp.toPx(), at(m)) }
            val a = markers.firstOrNull { it.kind == 0 }; val b = markers.firstOrNull { it.kind == 1 }
            with(Flags) {
                a?.let { flagAt(at(it), false, palette, left = b != null && (at(it) - at(b)).getDistance() < 24.dp.toPx()) }
                b?.let { flagAt(at(it), true, palette) }
            }
            highlight?.let { (lat, lon) -> px(wx(lon), wy(lat)).let { drawCircle(palette.routeCasing, 9.dp.toPx(), it); drawCircle(palette.accent, 6.dp.toPx(), it) } }
        }
        // Just left of the button that makes the map larger, as on the phone.
        if (tiles != null) Text(
            "© OpenStreetMap contributors",
            Modifier.align(Alignment.BottomEnd).padding(end = if (frame != null) ScreenPadding + MapButton + 8.dp else 8.dp, bottom = (frame?.cover ?: 0.dp) / 2 + if (frame != null) MapEdge else 4.dp)
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** All roads driven, by how often: the map of the Android app's roads page. */
@Composable
internal fun RoadsMap(lines: List<MapRoute>, often: List<Int>?, modifier: Modifier, description: String, frame: MapFrame?, highlight: Pair<Double, Double>?, centre: MapCentre, onTap: (Double, Double, Double) -> Unit) {
    val palette = LocalPalette.current
    val drawn = remember(lines, often, palette.isDark) {
        // The roads driven most lie on top.
        lines.indices.sortedBy { often?.getOrNull(it) ?: 0 }.mapNotNull { i -> val level = often?.getOrNull(i) ?: 0; line(lines[i], ROAD_DP[level], false, { 0 }) { roadColor(palette, level) } }
    }
    Ground(drawn, lines, modifier, emptyList(), highlight, description, null, frame, centre, null, emptyList(), null, onTap)
}

private val SOFT = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0.55f) })
/** Turned over and dimmed: light streets on dark ground. */
private val NIGHT = ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(-0.25f, -0.35f, -0.15f, 0f, 205f, -0.25f, -0.35f, -0.15f, 0f, 208f, -0.25f, -0.35f, -0.15f, 0f, 212f, 0f, 0f, 0f, 1f, 0f)))
