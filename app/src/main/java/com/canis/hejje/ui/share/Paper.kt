package com.canis.hejje.ui.share

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.withSave
import androidx.core.graphics.withTranslation
import com.canis.hejje.BuildConfig
import com.canis.hejje.R
import com.canis.hejje.domain.Coverage
import com.canis.hejje.domain.Formatter
import com.canis.hejje.domain.TripStats
import com.canis.hejje.ui.theme.LightPalette
import com.canis.hejje.ui.theme.drawWordmark
import java.io.OutputStream
import kotlin.math.max

/**
 * Pages of A4 made of blocks one below the other: what the trip report and the logbook share. [kind] stands at the
 * top right of the first page, [running] on top of the ones after it; [map]: a map is on it, and is credited.
 */
internal class Paper(val context: Context, val kind: String, val running: String, val map: Boolean = false) {
    fun str(id: Int, vararg args: Any) = context.getString(id, *args)

    /** Writes [blocks] as a PDF. */
    fun write(blocks: List<Block>, out: OutputStream) {
        val doc = PdfDocument()
        try {
            val pages = paginate(blocks)
            pages.forEachIndexed { i, page ->
                val p = doc.startPage(PdfDocument.PageInfo.Builder(WIDTH, HEIGHT, i + 1).create())
                drawPage(p.canvas, page, i, pages.size)
                doc.finishPage(p)
            }
            doc.writeTo(out)
        } finally {
            doc.close()
        }
    }

    /** Draws every page onto canvases from [page], e.g. bitmaps for a preview. */
    fun draw(blocks: List<Block>, only: Int = Int.MAX_VALUE, page: (Int) -> Canvas) {
        val pages = paginate(blocks)
        pages.take(only).forEachIndexed { i, b -> drawPage(page(i), b, i, pages.size) }
    }

    /** A piece of the report: its height, whether it must stay with the next one, and how to draw it at [top]. */
    class Block(val height: Float, val keepWithNext: Boolean = false, val gapBefore: Float = 0f, val withPrevious: Boolean = false, val draw: (Canvas, Float) -> Unit)

    private fun paginate(blocks: List<Block>): List<List<Pair<Block, Float>>> {
        val pages = ArrayList<MutableList<Pair<Block, Float>>>()
        var page = ArrayList<Pair<Block, Float>>().also { pages += it }
        val bottom = HEIGHT - MARGIN - FOOTER
        var y = MARGIN
        var i = 0
        while (i < blocks.size) {
            val b = blocks[i]
            // A title moves to the next page with what follows it.
            val need = b.gapBefore + b.height + if (b.keepWithNext) blocks.getOrNull(i + 1)?.let { it.gapBefore + it.height } ?: 0f else 0f
            if (y + need > bottom && page.isNotEmpty()) {
                // A note never starts a page on its own: the line above it comes along.
                // And its title with it, which would otherwise stay behind alone.
                val carried = ArrayDeque<Block>()
                if (b.withPrevious) while (page.size > 1 && (carried.isEmpty() || page.last().first.keepWithNext)) carried.addFirst(page.removeAt(page.lastIndex).first)
                page = ArrayList<Pair<Block, Float>>().also { pages += it }
                y = MARGIN + 22f // room for the running header
                for (c in carried) {
                    if (page.isNotEmpty()) y += c.gapBefore
                    page += c to y
                    y += c.height
                }
            }
            val top = if (page.isEmpty() && pages.size > 1) y else y + b.gapBefore
            page += b to top
            y = top + b.height
            i++
        }
        return pages
    }

    private fun drawPage(canvas: Canvas, blocks: List<Pair<Block, Float>>, index: Int, count: Int) {
        canvas.drawColor(0xFFFFFFFF.toInt())
        val small = text(8.5f, MUTED)
        if (index > 0) {
            canvas.drawText(ellipsize(running, small, CONTENT), MARGIN, MARGIN, small)
            line(canvas, MARGIN + 8f)
        }
        for ((b, top) in blocks) b.draw(canvas, top)
        val base = HEIGHT - MARGIN + 6f
        line(canvas, base - 14f)
        canvas.drawText(str(R.string.pdf_made, BuildConfig.VERSION_NAME) + if (map) "  ·  " + PaperMap.CREDIT else "", MARGIN, base, small)
        val pageText = str(R.string.pdf_page, index + 1, count)
        canvas.drawText(pageText, WIDTH - MARGIN - small.measureText(pageText), base, small)
    }

    /** The top of the first page: the wordmark, what this is, then its [name] and a line below. */
    fun header(name: String, below: String) = Block(84f) { cv, top ->
        cv.drawWordmark(context, str(R.string.brand_name), MARGIN, top + 20f, text(26f, LightPalette.accentText.toArgb()).apply { typeface = PaperFonts.wordmark(context) }, ACCENT)
        val label = text(8.5f, MUTED, medium = true).apply { letterSpacing = 0.08f }
        cv.drawText(kind.uppercase(), WIDTH - MARGIN - label.measureText(kind.uppercase()), top + 16f, label)
        val title = text(21f, INK).apply { typeface = PaperFonts.display(context) }
        cv.drawText(ellipsize(name, title, CONTENT), MARGIN, top + 58f, title)
        cv.drawText(ellipsize(below, text(10f, MUTED), CONTENT), MARGIN, top + 76f, text(10f, MUTED))
    }

    fun title(t: String) = Block(20f, keepWithNext = true, gapBefore = 22f) { cv, top -> cv.drawText(t, MARGIN, top + 13f, text(13f, INK, medium = true)) }

    /** The figures that matter most, on one panel: [columns] in a row with thin lines between them. */
    fun panel(items: List<Pair<String, String>>, columns: Int, gap: Float = 12f): Block {
        val rows = items.chunked(columns)
        val h = 40f
        return Block(rows.size * h + 14f, gapBefore = gap) { cv, top ->
            cv.drawRoundRect(RectF(MARGIN, top, WIDTH - MARGIN, top + rows.size * h + 14f), 12f, 12f, fill(PANEL))
            val w = (CONTENT - 16f) / columns
            rows.forEachIndexed { r, row ->
                val y = top + 7f + r * h
                row.forEachIndexed { i, (label, value) ->
                    val x = MARGIN + 8f + i * w
                    if (i > 0) cv.drawLine(x, y + 6f, x, y + h - 6f, stroke(RULE, 0.8f))
                    val lp = text(8f, MUTED)
                    cv.drawText(ellipsize(label, lp, w - 16f), x + 8f, y + 14f, lp)
                    val vp = text(13f, INK, medium = true)
                    while (vp.measureText(value) > w - 14f && vp.textSize > 9f) vp.textSize -= .5f
                    cv.drawText(ellipsize(value, vp, w - 12f), x + 8f, y + 31f, vp)
                }
            }
        }
    }

    /** Label over value, in a grid like the app's tiles. */
    fun figures(items: List<Pair<String, String>>, columns: Int = 3, gap: Float = 6f): List<Block> =
        items.chunked(columns).mapIndexed { i, row ->
            Block(36f, gapBefore = if (i == 0) gap else 2f) { cv, top ->
                val w = CONTENT / columns
                row.forEachIndexed { j, (label, value) ->
                    val x = MARGIN + j * w
                    val lp = text(8.5f, MUTED)
                    cv.drawText(ellipsize(label, lp, w - 8f), x, top + 10f, lp)
                    val vp = text(14f, INK, medium = true)
                    cv.drawText(ellipsize(value, vp, w - 8f), x, top + 28f, vp)
                }
            }
        }

    fun paragraph(t: String, size: Float, color: Int, gap: Float = 6f, withPrevious: Boolean = false): Block {
        val layout = wrap(t, text(size, color))
        return Block(layout.height.toFloat(), gapBefore = gap, withPrevious = withPrevious) { cv, top -> cv.withTranslation(MARGIN, top) { layout.draw(this) } }
    }

    /** What the app keeps behind an ⓘ, printed small under the section. */
    fun note(t: String) = paragraph(t, 8.5f, MUTED, gap = 6f, withPrevious = true)

    fun timeBar(s: TripStats, cover: Coverage?, f: Formatter): Block {
        val times = com.canis.hejje.ui.detail.TimeParts.of(s, cover)
        val parts = listOf(
            Triple(context.getString(R.string.stat_moving), times.moving, ACCENT),
            Triple(context.getString(R.string.stat_idle), times.idle, (ACCENT and 0x00FFFFFF) or 0x66000000),
            Triple(context.getString(R.string.stat_stopped), times.parked, RULE),
            Triple(context.getString(R.string.stat_no_gps), times.noGps, MUTED),
            Triple(context.getString(R.string.stat_unrecorded), times.unrecorded, (MUTED and 0x00FFFFFF) or 0x99000000.toInt()),
        ).filter { it.second > 0 }
        val total = parts.sumOf { it.second }.coerceAtLeast(1).toFloat()
        return Block(30f, gapBefore = 6f) { cv, top ->
            var x = MARGIN
            cv.withSave {
                clipPath(Path().apply { addRoundRect(RectF(MARGIN, top, WIDTH - MARGIN, top + 8f), 4f, 4f, Path.Direction.CW) })
                for ((_, ms, colour) in parts) {
                    val w = CONTENT * ms / total
                    drawRect(x, top, x + w, top + 8f, fill(colour))
                    x += w
                }
            }
            var lx = MARGIN
            val p = text(8.5f, MUTED)
            for ((label, ms, colour) in parts) {
                cv.drawCircle(lx + 3f, top + 21f, 3f, fill(colour))
                val t = "$label ${f.duration(ms)}"
                cv.drawText(t, lx + 10f, top + 24f, p)
                lx += 10f + p.measureText(t) + 16f
            }
        }
    }

    /** A line chart of [values] (NaN where unknown) between [low] and [high]. */
    fun chart(values: FloatArray, low: Float, high: Float, topLabel: String, colour: Int) = Block(86f, gapBefore = 8f) { cv, top ->
        val h = 70f
        val y0 = top + 14f
        cv.drawText(topLabel, MARGIN, top + 8f, text(8f, MUTED))
        cv.drawLine(MARGIN, y0, WIDTH - MARGIN, y0, stroke(RULE, 0.5f))
        cv.drawLine(MARGIN, y0 + h, WIDTH - MARGIN, y0 + h, stroke(RULE, 0.5f))
        val span = max(1e-3f, high - low)
        fun x(i: Int) = MARGIN + CONTENT * i / (values.size - 1).coerceAtLeast(1)
        fun y(v: Float) = y0 + h - h * ((v - low) / span).coerceIn(0f, 1f)
        val line = Path()
        val area = Path()
        var open = false
        var first = 0
        values.forEachIndexed { i, v ->
            if (v.isNaN()) {
                if (open) { area.lineTo(x(i - 1), y0 + h); area.lineTo(x(first), y0 + h); area.close() }
                open = false
            } else if (!open) {
                line.moveTo(x(i), y(v)); area.moveTo(x(i), y(v)); first = i; open = true
            } else {
                line.lineTo(x(i), y(v)); area.lineTo(x(i), y(v))
            }
        }
        if (open) { area.lineTo(x(values.size - 1), y0 + h); area.lineTo(x(first), y0 + h); area.close() }
        cv.drawPath(area, fill((colour and 0x00FFFFFF) or 0x22000000))
        cv.drawPath(line, stroke(colour, 1.4f))
    }

    /** Time per band as labelled bars, like the app's. */
    fun bands(heading: String, ms: List<Long>, f: Formatter, label: (Int) -> String): List<Block> {
        val peak = ms.maxOrNull()?.coerceAtLeast(1) ?: 1
        val head = Block(16f, keepWithNext = true, gapBefore = 8f) { cv, top -> cv.drawText(heading, MARGIN, top + 10f, text(8.5f, MUTED, medium = true)) }
        return listOf(head) + ms.mapIndexed { i, v ->
            Block(15f) { cv, top ->
                val p = text(9f, INK)
                cv.drawText(label(i), MARGIN, top + 10f, p)
                val bx = MARGIN + 110f
                val bw = CONTENT - 110f - 60f
                cv.drawRoundRect(RectF(bx, top + 4f, bx + bw, top + 10f), 3f, 3f, fill(PANEL))
                if (v > 0) cv.drawRoundRect(RectF(bx, top + 4f, bx + max(6f, bw * v / peak), top + 10f), 3f, 3f, fill(ACCENT))
                val t = f.duration(v)
                cv.drawText(t, WIDTH - MARGIN - p.measureText(t), top + 10f, p)
            }
        }
    }

    /** A line of a timeline: its time, a moment's number as on the map, the name and, after it, the rest. */
    fun timelineRow(time: String, mark: String?, title: String, detail: String): Block {
        val left = MARGIN + 44f
        val bold = text(9.5f, INK, medium = true)
        val quiet = text(9.5f, MUTED)
        val name = if (title.isEmpty()) "" else ellipsize(title, bold, CONTENT * .5f)
        val x = left + if (name.isEmpty()) 0f else 20f + bold.measureText(name) + 10f
        val more = wrap(detail, quiet, WIDTH - MARGIN - x)
        val h = max(19f, more.height + 8f)
        return Block(h) { cv, top ->
            cv.drawText(time, MARGIN, top + 13f, text(9.5f, MUTED))
            if (mark != null) {
                cv.drawCircle(left + 6f, top + 9.5f, 6.5f, fill(PaperMap.MARK))
                val p = text(7.5f, 0xFFFFFFFF.toInt(), medium = true)
                cv.drawText(mark, left + 6f - p.measureText(mark) / 2, top + 12.2f, p)
            } else if (name.isNotEmpty()) cv.drawCircle(left + 6f, top + 9.5f, 3f, fill(ACCENT))
            cv.drawText(name, left + 20f, top + 13f, bold)
            cv.withTranslation(x, top + 2.5f) { more.draw(this) }
            cv.drawLine(left, top + h - 1f, WIDTH - MARGIN, top + h - 1f, stroke(RULE, .5f))
        }
    }

    /** One line of a wide table: a cell to each of [widths] (parts of the page); those in [right] end where their column does, the one at [wrap] takes the lines it needs. */
    fun gridRow(cells: List<String>, widths: List<Float>, right: Set<Int>, wrap: Int = -1, header: Boolean = false, bold: Boolean = false): Block {
        val p = if (header) text(7.5f, MUTED, medium = true) else text(8.5f, INK, medium = bold)
        val long = cells.getOrNull(wrap)?.takeIf { !header }?.let { wrap(it, p, CONTENT * widths[wrap] - 7f) }
        val h = if (header) 18f else max(20f, (long?.height ?: 0) + 9f)
        return Block(h, gapBefore = if (header) 12f else 0f, keepWithNext = header) { cv, top ->
            var x = MARGIN
            cells.forEachIndexed { i, cell ->
                val w = CONTENT * widths[i]
                if (i == wrap && long != null) cv.withTranslation(x, top + 13f - long.getLineBaseline(0)) { long.draw(this) }
                else {
                    val t = ellipsize(cell, p, w - 7f)
                    cv.drawText(t, if (i in right) x + w - p.measureText(t) else x, top + 13f, p)
                }
                x += w
            }
            val y = top + h - .5f
            cv.drawLine(MARGIN, y, WIDTH - MARGIN, y, stroke(if (header) INK else RULE, if (header) .8f else .5f))
        }
    }

    fun tableRow(cells: List<String>, widths: List<Float>, header: Boolean = false, dot: Int? = null): Block {
        val p = if (header) text(8.5f, MUTED, medium = true) else text(9.5f, INK)
        // The last column wraps; the others are short.
        val lastW = CONTENT * widths.last() - 4f
        val last = wrap(cells.last(), p, lastW)
        val h = max(16f, last.height + 6f)
        return Block(h, gapBefore = if (header) 6f else 0f) { cv, top ->
            var x = MARGIN
            cells.forEachIndexed { i, cell ->
                val w = CONTENT * widths[i]
                if (i == cells.lastIndex) {
                    cv.withTranslation(x, top + 2f) { last.draw(this) }
                } else {
                    var tx = x
                    if (i == 1 && dot != null) { cv.drawCircle(x + 3f, top + 9f, 3f, fill(dot)); tx += 10f }
                    cv.drawText(ellipsize(cell, p, w - 6f - (tx - x)), tx, top + 12f, p)
                }
                x += w
            }
            cv.drawLine(MARGIN, top + h - 1f, WIDTH - MARGIN, top + h - 1f, stroke(RULE, 0.5f))
        }
    }

    fun text(size: Float, color: Int, medium: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        this.color = color
        typeface = if (medium) PaperFonts.semibold(context) else PaperFonts.regular(context)
    }

    fun fill(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

    fun stroke(color: Int, width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color; style = Paint.Style.STROKE; strokeWidth = width; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND
    }

    fun line(cv: Canvas, y: Float) = cv.drawLine(MARGIN, y, WIDTH - MARGIN, y, stroke(RULE, 0.6f))

    fun wrap(t: String, p: TextPaint, width: Float = CONTENT): StaticLayout =
        StaticLayout.Builder.obtain(t, 0, t.length, p, width.toInt()).setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(1.5f, 1f).build()

    fun ellipsize(t: String, p: Paint, width: Float): String {
        if (p.measureText(t) <= width) return t
        var end = t.length
        while (end > 1 && p.measureText(t, 0, end) + p.measureText("…") > width) end--
        return t.substring(0, end).trimEnd() + "…"
    }

    companion object {
        /** A4 in points (1/72 inch). */
        const val WIDTH = 595
        const val HEIGHT = 842
        const val MARGIN = 48f
        const val CONTENT = WIDTH - 2 * MARGIN
        private const val FOOTER = 28f
        const val INK = PaperMap.INK
        const val MUTED = 0xFF574E43.toInt()
        const val RULE = 0xFFDFD6CB.toInt()
        const val PANEL = 0xFFF6F2ED.toInt()
        val ACCENT = LightPalette.accent.toArgb()
        val BRAKE = LightPalette.brake.toArgb()
    }
}
