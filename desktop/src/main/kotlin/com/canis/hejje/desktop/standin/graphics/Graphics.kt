/* Android's drawing, over the same Skia it uses itself. */
package android.graphics

import org.jetbrains.skia.ClipMode
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.PaintStrokeCap
import org.jetbrains.skia.PaintStrokeJoin
import java.nio.ByteBuffer
import java.nio.ByteOrder

class PointF(@JvmField val x: Float, @JvmField val y: Float)
class RectF(@JvmField val left: Float, @JvmField val top: Float, @JvmField val right: Float, @JvmField val bottom: Float)
class Matrix { internal var sx = 1f; internal var sy = 1f; fun setScale(x: Float, y: Float) { sx = x; sy = y } }

class Bitmap internal constructor(internal val skia: org.jetbrains.skia.Bitmap) {
    enum class Config { ARGB_8888 }
    val width get() = skia.width
    val height get() = skia.height
    fun recycle() = skia.close()

    /** Rows of plain ARGB, as Android has them. */
    fun setPixels(argb: IntArray, offset: Int, stride: Int, x: Int, y: Int, w: Int, h: Int) {
        require(offset == 0 && x == 0 && y == 0 && w == width && h == height && stride == w)
        val b = ByteBuffer.allocate(w * h * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (p in argb) {
            val a = p ushr 24
            fun k(c: Int) = (c * a + 127) / 255
            b.putInt(a shl 24 or (k(p shr 16 and 255) shl 16) or (k(p shr 8 and 255) shl 8) or k(p and 255))
        }
        skia.installPixels(info(w, h, ColorType.BGRA_8888, ColorAlphaType.PREMUL), b.array(), w * 4)
    }

    fun getPixels(out: IntArray, offset: Int, stride: Int, x: Int, y: Int, w: Int, h: Int) {
        val b = ByteBuffer.wrap(skia.readPixels(info(w, h, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL), w * 4, x, y)!!).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
        for (row in 0 until h) b.get(out, offset + row * stride, w)
    }

    /** As the map engine takes it. */
    internal fun rgba(): ByteArray = skia.readPixels(info(width, height, ColorType.RGBA_8888, ColorAlphaType.PREMUL), width * 4, 0, 0)!!

    companion object {
        private fun info(w: Int, h: Int, type: ColorType, alpha: ColorAlphaType) = ImageInfo(w, h, type, alpha)
        internal fun of(w: Int, h: Int) = Bitmap(org.jetbrains.skia.Bitmap().apply { allocPixels(info(w, h, ColorType.BGRA_8888, ColorAlphaType.PREMUL)); erase(0) })
        fun createBitmap(argb: IntArray, w: Int, h: Int, config: Config) = of(w, h).apply { setPixels(argb, 0, w, 0, 0, w, h) }
        fun createBitmap(b: Bitmap, x: Int, y: Int, w: Int, h: Int, m: Matrix, filter: Boolean) = of(w, h).also { out ->
            val c = org.jetbrains.skia.Canvas(out.skia)
            if (m.sx < 0) c.translate(w.toFloat(), 0f)
            if (m.sy < 0) c.translate(0f, h.toFloat())
            c.scale(m.sx, m.sy)
            c.drawImage(Image.makeFromBitmap(b.skia), -x.toFloat(), -y.toFloat())
        }
    }
}

object BitmapFactory {
    class Options { var inScaled = true; var inPremultiplied = true; var inPreferredConfig = Bitmap.Config.ARGB_8888 }
    fun decodeByteArray(bytes: ByteArray, from: Int, size: Int, o: Options): Bitmap? = runCatching {
        Bitmap(org.jetbrains.skia.Bitmap.makeFromImage(Image.makeFromEncoded(bytes.copyOfRange(from, from + size))))
    }.getOrNull()
}

class Paint(flags: Int = 0) {
    enum class Style { FILL, STROKE }
    enum class Cap(internal val skia: PaintStrokeCap) { BUTT(PaintStrokeCap.BUTT), ROUND(PaintStrokeCap.ROUND) }
    enum class Join(internal val skia: PaintStrokeJoin) { MITER(PaintStrokeJoin.MITER), ROUND(PaintStrokeJoin.ROUND) }
    internal val skia = org.jetbrains.skia.Paint().apply { isAntiAlias = flags and ANTI_ALIAS_FLAG != 0 }
    var color: Int get() = skia.color; set(v) { skia.color = v }
    var strokeWidth: Float get() = skia.strokeWidth; set(v) { skia.strokeWidth = v }
    var style = Style.FILL
        set(v) { field = v; skia.mode = if (v == Style.FILL) PaintMode.FILL else PaintMode.STROKE }
    var strokeCap = Cap.BUTT
        set(v) { field = v; skia.strokeCap = v.skia }
    var strokeJoin = Join.MITER
        set(v) { field = v; skia.strokeJoin = v.skia }
    companion object { const val ANTI_ALIAS_FLAG = 1 }
}

class Path internal constructor(internal val made: org.jetbrains.skia.Path?) {
    constructor() : this(null)
    private val builder = org.jetbrains.skia.PathBuilder()
    internal val skia get() = made ?: builder.snapshot()
    fun moveTo(x: Float, y: Float) { builder.moveTo(x, y) }
    fun lineTo(x: Float, y: Float) { builder.lineTo(x, y) }
    fun cubicTo(a: Float, b: Float, c: Float, d: Float, e: Float, f: Float) { builder.cubicTo(a, b, c, d, e, f) }
    fun close() { builder.closePath() }
}

class Canvas(b: Bitmap) {
    internal val skia = org.jetbrains.skia.Canvas(b.skia)
    fun translate(x: Float, y: Float) { skia.translate(x, y) }
    fun scale(x: Float, y: Float) { skia.scale(x, y) }
    fun drawLine(x0: Float, y0: Float, x1: Float, y1: Float, p: Paint) { skia.drawLine(x0, y0, x1, y1, p.skia) }
    fun drawCircle(x: Float, y: Float, r: Float, p: Paint) { skia.drawCircle(x, y, r, p.skia) }
    fun drawRect(r: RectF, p: Paint) { skia.drawRect(org.jetbrains.skia.Rect(r.left, r.top, r.right, r.bottom), p.skia) }
    fun drawRoundRect(l: Float, t: Float, r: Float, b: Float, rx: Float, ry: Float, p: Paint) { skia.drawRRect(org.jetbrains.skia.RRect.makeLTRB(l, t, r, b, rx, ry), p.skia) }
    fun drawPath(path: Path, p: Paint) { skia.drawPath(path.skia, p.skia) }
    internal fun clip(path: Path, draw: Canvas.() -> Unit) { skia.save(); skia.clipPath(path.skia, ClipMode.INTERSECT, true); draw(); skia.restore() }
}
