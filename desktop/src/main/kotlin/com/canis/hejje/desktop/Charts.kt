package com.canis.hejje.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** At most [max] points with each stretch's lowest and highest kept, so that no peak is lost. */
fun thinned(v: FloatArray, max: Int): Pair<IntArray, FloatArray> {
    if (v.size <= max) return IntArray(v.size) { it } to v
    val at = ArrayList<Int>()
    val step = v.size * 2.0 / max
    var i = 0.0
    while (i < v.size) {
        val from = i.toInt(); val to = minOf(v.size, (i + step).toInt().coerceAtLeast(from + 1))
        var lo = -1; var hi = -1
        for (k in from until to) if (!v[k].isNaN()) { if (lo < 0 || v[k] < v[lo]) lo = k; if (hi < 0 || v[k] > v[hi]) hi = k }
        if (lo < 0) at += from else if (lo == hi) at += lo else { at += minOf(lo, hi); at += maxOf(lo, hi) }
        i += step
    }
    return at.toIntArray() to FloatArray(at.size) { v[at[it]] }
}

/** A line over the time of the drive. A gap stays a gap: not known is not zero. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun LineChart(title: String, values: FloatArray, stepMs: Int, unit: String, color: Color, modifier: Modifier = Modifier, zero: Boolean = true) {
    if (values.none { !it.isNaN() }) return
    val (at, v) = remember(values) { thinned(values, 900) }
    val known = v.filter { !it.isNaN() }
    val top = known.max()
    val low = if (zero) minOf(0f, known.min()) else known.min()
    var mouse by remember(values) { mutableStateOf<Float?>(null) }
    val grid = MaterialTheme.colorScheme.outlineVariant
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val i = mouse?.let { m -> (m * (values.size - 1)).toInt().coerceIn(values.indices) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                if (i == null) "highest ${"%,.0f".format(top)} $unit" else "${clock(i.toLong() * stepMs)}   ${if (values[i].isNaN()) "–" else "%,.0f".format(values[i])} $unit",
                style = MaterialTheme.typography.bodySmall, color = ink,
            )
        }
        Canvas(
            Modifier.fillMaxWidth().height(110.dp).semantics { contentDescription = "$title, highest ${"%.0f".format(top)} $unit" }
                .onPointerEvent(PointerEventType.Move) { mouse = (it.changes.first().position.x / size.width).coerceIn(0f, 1f) }.onPointerEvent(PointerEventType.Exit) { mouse = null },
        ) {
            val span = (top - low).takeIf { it > 0 } ?: 1f
            fun y(x: Float) = size.height * (1 - (x - low) / span * 0.94f)
            for (k in 0..3) drawLine(grid, Offset(0f, size.height * k / 3), Offset(size.width, size.height * k / 3))
            val path = Path()
            var open = false
            for (k in v.indices) { if (v[k].isNaN()) { open = false; continue }; val x = size.width * at[k] / (values.size - 1).coerceAtLeast(1); if (open) path.lineTo(x, y(v[k])) else path.moveTo(x, y(v[k])); open = true }
            drawPath(path, color, style = Stroke(1.8.dp.toPx(), join = StrokeJoin.Round))
            mouse?.let { drawLine(ink, Offset(it * size.width, 0f), Offset(it * size.width, size.height)) }
        }
    }
}

class Bar(val label: String, val value: Double, val text: String)

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun BarChart(title: String, bars: List<Bar>, modifier: Modifier = Modifier) {
    if (bars.isEmpty()) return
    val palette = LocalPalette.current
    val grid = MaterialTheme.colorScheme.outlineVariant
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val top = bars.maxOf { it.value }.takeIf { it > 0 } ?: 1.0
    var on by remember(bars) { mutableStateOf<Int?>(null) }
    val shown = on?.takeIf { it in bars.indices }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(shown?.let { "${bars[it].label}   ${bars[it].text}" } ?: "most: ${bars.maxBy { it.value }.let { "${it.text} in ${it.label}" }}", style = MaterialTheme.typography.bodySmall, color = ink)
        }
        Canvas(
            Modifier.fillMaxWidth().height(150.dp).semantics { contentDescription = title + ": " + bars.takeLast(12).joinToString { "${it.label} ${it.text}" } }
                .onPointerEvent(PointerEventType.Move) { on = (it.changes.first().position.x / size.width * bars.size).toInt() }.onPointerEvent(PointerEventType.Exit) { on = null },
        ) {
            for (k in 0..3) drawLine(grid, Offset(0f, size.height * k / 3), Offset(size.width, size.height * k / 3))
            val w = size.width / bars.size
            val gap = (w * 0.25f).coerceAtMost(8.dp.toPx())
            val wide = minOf(w - gap, 48.dp.toPx())
            bars.forEachIndexed { i, b ->
                val h = (size.height * 0.96f * (b.value / top)).toFloat()
                drawRoundRect(if (i == shown) palette.accent else palette.accent.copy(alpha = 0.75f), Offset(i * w + (w - wide) / 2, size.height - h), Size(wide, h), CornerRadius(3.dp.toPx()))
            }
        }
        if (bars.size <= 12) Row(Modifier.fillMaxWidth()) { for (b in bars) Text(b.label, Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 1, style = MaterialTheme.typography.labelSmall, color = ink) }
        else Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { for (b in listOf(bars.first(), bars[bars.size / 2], bars.last())) Text(b.label, style = MaterialTheme.typography.labelSmall, color = ink) }
    }
}

fun clock(ms: Long): String { val m = ms / 60_000; return if (m >= 60) "%d:%02d h".format(m / 60, m % 60) else "$m min" }
