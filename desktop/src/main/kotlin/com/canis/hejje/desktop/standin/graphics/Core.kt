package androidx.core.graphics

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Path

fun createBitmap(width: Int, height: Int) = Bitmap.of(width, height)
fun Canvas.withClip(path: Path, draw: Canvas.() -> Unit) = clip(path, draw)
object PathParser { fun createPathFromPathData(d: String) = Path(org.jetbrains.skia.Path.makeFromSVGString(d)) }
fun String.toColorInt(): Int = java.lang.Long.parseLong(removePrefix("#"), 16).toInt() or (if (length == 7) 0xFF000000.toInt() else 0)
