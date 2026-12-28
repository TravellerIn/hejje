package com.canis.hejje.ui.map

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.canis.hejje.ui.theme.Palette

/** The start and finish flags of the Android app's maps, drawn the same way: the pole stands on the exact point. */
object Flags {
    const val WIDTH_DP = 28f
    const val HEIGHT_DP = 34f
    const val BASE_DP = 4f

    /** One unit is one dp; the picture's top left corner is the origin. */
    fun DrawScope.flag(finish: Boolean, palette: Palette) {
        val ink = if (palette.isDark) Color(0xFFECE9E6) else Color(0xFF1C1B1A)
        val base = Offset(BASE_DP, HEIGHT_DP - BASE_DP)
        val top = 2f
        drawLine(palette.routeCasing, base, Offset(BASE_DP, top), 4.5f, StrokeCap.Round)
        drawLine(ink, base, Offset(BASE_DP, top), 2f, StrokeCap.Round)
        val left = BASE_DP + 1f; val right = WIDTH_DP - 1.5f; val bottom = top + 15f; val w = right - left
        val cloth = Path().apply {
            moveTo(left, top)
            cubicTo(left + w * 0.35f, top - 2f, left + w * 0.65f, top + 2.5f, right, top + 0.5f)
            lineTo(right, bottom + 0.5f)
            cubicTo(left + w * 0.65f, bottom + 2.5f, left + w * 0.35f, bottom - 2f, left, bottom)
            close()
        }
        drawPath(cloth, if (finish) Color.White else palette.accent)
        if (finish) clipPath(cloth) {
            val cw = w / 4; val ch = (bottom - top + 3f) / 3
            for (r in 0 until 3) for (c in 0 until 4) if ((r + c) % 2 == 0) drawRect(Color(0xFF1C1B1A), Offset(left + c * cw, top - 2f + r * ch), Size(cw, ch))
        }
        drawPath(cloth, palette.routeCasing, style = Stroke(1.5f))
        drawCircle(palette.routeCasing, 3.5f, base)
        drawCircle(if (finish) Color(0xFF1C1B1A) else palette.accent, 2.2f, base)
    }

    /** With its pole at [at]; [left]: turned over, for the start of a round trip. */
    fun DrawScope.flagAt(at: Offset, finish: Boolean, palette: Palette, left: Boolean = false) {
        val d = density
        translate(at.x, at.y) { scale(if (left) -d else d, d, Offset.Zero) { translate(-BASE_DP, -(HEIGHT_DP - BASE_DP)) { flag(finish, palette) } } }
    }
}

@Composable
internal fun rememberFlags(palette: Palette): Pair<Bitmap, Bitmap> = remember(palette.isDark) {
    fun make(finish: Boolean): Bitmap {
        val k = 3f
        val image = ImageBitmap((Flags.WIDTH_DP * k).toInt(), (Flags.HEIGHT_DP * k).toInt())
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(image.width.toFloat(), image.height.toFloat())) { scale(k, k, Offset.Zero) { with(Flags) { flag(finish, palette) } } }
        return Bitmap(image)
    }
    make(false) to make(true)
}
