package com.canis.hejje.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.canis.hejje.ui.theme.LocalPalette
import kotlin.math.roundToInt

/** What a drive's graphs lie over, as shares of their width: its [nights], where it was [parked], and its first and last time in words. */
class GraphTime(val nights: List<Pair<Float, Float>>, val parked: List<Float>, val start: String, val end: String)

/** The night behind a graph, and a dotted line where the vehicle stood parked. */
internal fun DrawScope.graphTime(over: GraphTime?, night: Color, ink: Color) {
    if (over == null) return
    for ((a, b) in over.nights) drawRect(night.copy(alpha = .16f), Offset(a * size.width, 0f), Size((b - a) * size.width, size.height))
    val dots = PathEffect.dashPathEffect(floatArrayOf(.1f, 7.dp.toPx()))
    for (p in over.parked) drawLine(ink, Offset(p * size.width, 0f), Offset(p * size.width, size.height), 3.dp.toPx(), StrokeCap.Round, dots)
}

/** When the graph above begins and ends. */
@Composable
internal fun GraphEnds(over: GraphTime?, modifier: Modifier = Modifier) {
    if (over == null) return
    Row(modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        for (t in listOf(over.start, over.end)) Text(t, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Tap a place on it or drag along it: [onAt] gets how far along that is, 0 to 1. */
@Composable
internal fun Modifier.along(key: Any?, onAt: (Float) -> Unit): Modifier {
    val now by rememberUpdatedState(onAt)
    return pointerInput(key) { detectTapGestures { now((it.x / size.width).coerceIn(0f, 1f)) } }
        .pointerInput(key) { detectHorizontalDragGestures { change, _ -> now((change.position.x / size.width).coerceIn(0f, 1f)) } }
}

/**
 * A figure over the drive as a filled line, with its scale written on it. Where a value is not known (NaN)
 * the line has a gap. [picked] is the value at [selected], said top right.
 */
@Composable
internal fun Graph(
    values: FloatArray, low: Float, high: Float, topLabel: String, bottomLabel: String?, description: String, modifier: Modifier = Modifier, tall: Dp = 118.dp,
    selected: Int = -1, picked: String? = null, onSelect: ((Int) -> Unit)? = null, over: GraphTime? = null,
) {
    val palette = LocalPalette.current
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.labelMedium
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(topLabel, style = style, color = colors.onSurfaceVariant)
            if (picked != null) Text(picked, style = style, color = palette.accentText)
        }
        Box {
            Canvas(
                Modifier.fillMaxWidth().height(tall).semantics { contentDescription = description }
                    .then(if (onSelect == null || values.isEmpty()) Modifier else Modifier.along(values.size) { onSelect((it * (values.size - 1)).roundToInt()) }),
            ) {
                val w = size.width
                val h = size.height
                graphTime(over, palette.night, colors.onSurfaceVariant)
                if (values.size >= 2 && high > low) {
                    fun x(i: Int) = w * i / (values.size - 1)
                    fun y(v: Float) = h - ((v - low) / (high - low)).coerceIn(0f, 1f) * h
                    val lines = ArrayList<Path>()
                    var i = 0
                    while (i < values.size) {
                        if (values[i].isNaN()) { i++; continue }
                        val start = i
                        val line = Path().apply { moveTo(x(i), y(values[i])) }
                        i++
                        while (i < values.size && !values[i].isNaN()) { line.lineTo(x(i), y(values[i])); i++ }
                        if (i - 1 == start) line.lineTo(x(start) + 1f, y(values[start]))
                        drawPath(Path().apply { addPath(line); lineTo(x(i - 1), h); lineTo(x(start), h); close() }, colors.primaryContainer.copy(alpha = .7f))
                        lines += line
                    }
                    for (k in 0..2) drawLine(colors.outlineVariant, Offset(0f, h * k / 2f), Offset(w, h * k / 2f), 1.dp.toPx())
                    for (line in lines) drawPath(line, palette.accentText, style = Stroke(2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
                if (selected in values.indices) {
                    val x = w * selected / (values.size - 1).coerceAtLeast(1)
                    drawLine(colors.onSurface, Offset(x, 0f), Offset(x, h), 2.dp.toPx())
                    val v = values[selected]
                    if (!v.isNaN() && high > low) drawCircle(colors.onSurface, 6.dp.toPx(), Offset(x, h - ((v - low) / (high - low)).coerceIn(0f, 1f) * h))
                }
            }
            if (bottomLabel != null) Text(bottomLabel, Modifier.align(Alignment.BottomStart).padding(start = 4.dp, bottom = 4.dp), style = style, color = colors.onSurfaceVariant)
        }
        GraphEnds(over)
    }
}
