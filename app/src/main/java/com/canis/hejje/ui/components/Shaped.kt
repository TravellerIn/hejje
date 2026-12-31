package com.canis.hejje.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin

/** The shapes behind Hejje's icons. Each kind of thing has one of its own, so a list can be told apart at a glance. */
enum class Blob(val shape: Shape) {
    CLOVER(wavy(4, .15, PI)), SCALLOP(wavy(12, .045)), GEM(wavy(6, .045)), SUN(wavy(8, .1)), TRIANGLE(wavy(3, .15)), OCTAGON(square(6.0, .86f)),
    SQUARE(square(4.5, .94f)), DIAMOND(wavy(4, .07)), CIRCLE(square(2.0, .94f)), FLOWER(wavy(5, .12)), COOKIE(wavy(9, .06)),
}

private const val CORNERS = 96

/** A circle whose edge goes out and in [n] times, by [depth] of its size. */
private fun wavy(n: Int, depth: Double, turn: Double = 0.0): Shape = GenericShape { size, _ ->
    for (k in 0 until CORNERS) {
        val a = 2 * PI * k / CORNERS
        val r = .48 * (1 + depth * cos(n * a + turn)) / (1 + depth)
        val x = (size.width * (.5 + r * sin(a))).toFloat()
        val y = (size.height * (.5 - r * cos(a))).toFloat()
        if (k == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}

/** A square with corners as round as [e] says: 2 is a circle. */
private fun square(e: Double, part: Float): Shape = GenericShape { size, _ ->
    for (k in 0 until CORNERS) {
        val a = 2 * PI * k / CORNERS
        fun at(v: Double) = .5 + part / 2 * sign(v) * abs(v).pow(2 / e)
        val x = (size.width * at(cos(a))).toFloat()
        val y = (size.height * at(sin(a))).toFloat()
        if (k == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}

/** An icon in its shape: the mark at the start of every row. */
@Composable
fun ShapeMark(
    icon: ImageVector?, modifier: Modifier = Modifier, blob: Blob = Blob.SQUARE, size: Dp = 44.dp,
    back: Color = MaterialTheme.colorScheme.surfaceContainerHighest, ink: Color = MaterialTheme.colorScheme.onSurface,
) = Box(modifier.size(size).clip(blob.shape).background(back), contentAlignment = Alignment.Center) {
    if (icon != null) Icon(icon, null, Modifier.size(size * .48f), tint = ink)
}

/** The top of a page: its icon in a large shape, its name, and one line on what it is or how things stand. */
@Composable
fun PageHead(title: String, icon: ImageVector, summary: String? = null, inset: Dp = ScreenPadding, blob: Blob = Blob.COOKIE) = Row(
    Modifier.fillMaxWidth().padding(horizontal = inset).padding(bottom = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    ShapeMark(icon, blob = blob, size = 64.dp, back = MaterialTheme.colorScheme.primaryContainer, ink = MaterialTheme.colorScheme.onPrimaryContainer)
    Column(Modifier.weight(1f)) {
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onBackground, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (summary != null) Text(summary, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** What a page or a sheet over a map ends in at its top. */
val SheetShape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)

/** Tile [i] of [n] that stand below each other in a list too long for a [RowGroup]. */
fun tileShape(i: Int, n: Int) = (if (i == 0) 22.dp else 6.dp).let { top -> (if (i == n - 1) 22.dp else 6.dp).let { RoundedCornerShape(top, top, it, it) } }

@Composable
fun RowOf(i: Int, n: Int, inset: Dp = ScreenPadding, content: @Composable () -> Unit) = CompositionLocalProvider(LocalRowGroup provides true) {
    Box(Modifier.padding(horizontal = inset).padding(top = if (i == 0) 0.dp else 3.dp).fillMaxWidth().clip(tileShape(i, n))) { content() }
}

/** One row of a list: a mark, a name with a line below it, and what stands at its end. */
@Composable
fun ListRow(
    title: String, summary: String? = null, mark: (@Composable () -> Unit)? = null, inset: Dp = ScreenPadding, enabled: Boolean = true,
    back: Color = MaterialTheme.colorScheme.surfaceContainerLow, lines: Int = 3, below: (@Composable () -> Unit)? = null, end: (@Composable RowScope.() -> Unit)? = null, onClick: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.rowTile(inset, back).then(if (onClick != null) Modifier.clickable(enabled = enabled, onClick = onClick) else Modifier.semantics(mergeDescendants = end == null) {})
            .heightIn(min = 60.dp).padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        mark?.invoke()
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = colors.onSurface.copy(alpha = if (enabled) 1f else .5f), maxLines = lines, overflow = TextOverflow.Ellipsis)
            if (!summary.isNullOrEmpty()) Text(summary, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            below?.invoke()
        }
        end?.invoke(this)
    }
}

/** The arrow of a row that opens something. */
@Composable
fun Chevron() = Icon(HejjeIcons.ChevronRight, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)

/** A name with its value at the end. */
@Composable
fun ValueRow(name: String, value: String, inset: Dp = ScreenPadding, valueStyle: TextStyle = MaterialTheme.typography.titleSmall) =
    ListRow(name, inset = inset, end = { Text(value, style = valueStyle, color = MaterialTheme.colorScheme.onSurface) })

private val ButtonShape = RoundedCornerShape(26.dp)
private val ButtonRoom = PaddingValues(horizontal = 22.dp, vertical = 10.dp)

/** The one thing a page is there to do. */
@Composable
fun MainButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) = Button(
    onClick, modifier.heightIn(min = 52.dp), enabled, ButtonShape, contentPadding = ButtonRoom, content = content,
    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary),
)

/** What else can be done. */
@Composable
fun TonalButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) = Button(
    onClick, modifier.heightIn(min = 52.dp), enabled, ButtonShape, contentPadding = ButtonRoom, content = content,
    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = MaterialTheme.colorScheme.onSurface),
)
