package com.canis.hejje.ui.share

import android.content.Context
import com.canis.hejje.R
import com.canis.hejje.domain.Csv
import com.canis.hejje.domain.Formatter
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** One trip in the logbook. [from] and [to] are null when no name is known; [gapMs]: driven without GPS or without being recorded. */
class LogRow(
    val start: Long, val end: Long, val from: String?, val to: String?, val purpose: String, val vehicle: String, val passenger: Boolean, val tags: List<String>,
    val distanceM: Double, val driveMs: Long, val movingMs: Long, val parkedMs: Long, val gapMs: Long,
)

/** The trips of any time as a table, on paper or for a spreadsheet: what a trip says of itself, nothing made up. */
object Logbook {
    private val WIDTHS = listOf(0.09f, 0.075f, 0.175f, 0.175f, 0.26f, 0.095f, 0.13f)
    private val WIDTHS_CARS = listOf(0.09f, 0.075f, 0.15f, 0.15f, 0.215f, 0.12f, 0.085f, 0.115f)

    /** "1 – 30 December 2026", as short as it can be said. */
    fun span(from: LocalDate, to: LocalDate): String {
        val all = DateTimeFormatter.ofPattern("d MMMM yyyy")
        return when {
            from == to -> from.format(all)
            from.dayOfMonth == 1 && to == from.withDayOfMonth(from.lengthOfMonth()) -> from.format(DateTimeFormatter.ofPattern("LLLL yyyy"))
            from.year == to.year && from.month == to.month -> "${from.dayOfMonth} – ${to.format(all)}"
            from.year == to.year -> from.format(DateTimeFormatter.ofPattern("d MMMM")) + " – " + to.format(all)
            else -> from.format(all) + " – " + to.format(all)
        }
    }

    internal fun paper(context: Context, title: String) = Paper(context, context.getString(R.string.logbook), context.getString(R.string.logbook) + "  ·  " + title)

    /** [below]: which vehicle and tag, and how many trips. */
    internal fun blocks(p: Paper, title: String, below: String, rows: List<LogRow>, f: Formatter, zone: ZoneId = ZoneId.systemDefault()): List<Paper.Block> = with(p) {
        val out = ArrayList<Paper.Block>()
        out += header(title, below)
        val day = { ms: Long -> Instant.ofEpochMilli(ms).atZone(zone).toLocalDate() }
        out += panel(
            listOf(
                str(R.string.insights_trips) to rows.size.toString(), str(R.string.stat_distance) to f.distance(rows.sumOf { it.distanceM }),
                str(R.string.stat_time) to f.duration(rows.sumOf { it.driveMs }), str(R.string.logbook_days) to rows.map { day(it.start) }.distinct().size.toString(),
            ),
            columns = 4, gap = 6f,
        )
        val cars = rows.map { it.vehicle }.distinct().size > 1
        val widths = if (cars) WIDTHS_CARS else WIDTHS
        val right = setOf(widths.size - 2, widths.size - 1)
        fun line(date: String, start: String, from: String, to: String, purpose: String, car: String, km: String, time: String) =
            if (cars) listOf(date, start, from, to, purpose, car, km, time) else listOf(date, start, from, to, purpose, km, time)
        out += gridRow(
            line(str(R.string.logbook_date), str(R.string.logbook_start), str(R.string.logbook_from), str(R.string.logbook_to), str(R.string.logbook_purpose), str(R.string.logbook_vehicle), f.distanceUnit, str(R.string.stat_time)),
            widths, right, header = true,
        )
        // The year only where the book holds more than one.
        val dates = DateTimeFormatter.ofPattern(if (rows.map { day(it.start).year }.distinct().size > 1) "d MMM yy" else "d MMM")
        rows.sortedBy { it.start }.forEach { r ->
            out += gridRow(
                line(day(r.start).format(dates), f.time(r.start), r.from ?: "–", r.to ?: "–", r.purpose.replace(Regex("\\s+"), " ").ifEmpty { "–" }, r.vehicle, number(r.distanceM, f) + if (r.gapMs > 0) "*" else "", f.duration(r.driveMs)),
                widths, right, wrap = 4,
            )
        }
        out += gridRow(line(str(R.string.logbook_total), "", "", "", "", "", number(rows.sumOf { it.distanceM }, f), f.duration(rows.sumOf { it.driveMs })), widths, right, bold = true)
        val parked = rows.sumOf { it.parkedMs }
        out += paragraph(str(R.string.logbook_time_note) + if (parked > 0) " " + str(R.string.logbook_parked_note, f.duration(parked)) else "", 8.5f, Paper.MUTED, gap = 10f)
        val gaps = rows.filter { it.gapMs > 0 }
        if (gaps.isNotEmpty()) out += paragraph("* " + str(R.string.logbook_gap_note, f.duration(gaps.sumOf { it.gapMs })), 8.5f, Paper.MUTED, gap = 3f)
        if (rows.any { it.purpose.isBlank() }) out += paragraph("– " + str(R.string.logbook_no_purpose), 8.5f, Paper.MUTED, gap = 3f)
        out
    }

    /** Always one decimal, so that a column of them reads as one. The total is added up unrounded. */
    private fun number(m: Double, f: Formatter) = String.format(java.util.Locale.getDefault(), "%.1f", m / if (f.miles) 1609.344 else 1000.0)

    /** Every trip with all that is known of it; hours and distances as numbers, dates as spreadsheets read them. */
    fun csv(rows: List<LogRow>, miles: Boolean, zone: ZoneId = ZoneId.systemDefault()): String {
        val unit = if (miles) "mi" else "km"
        val time = DateTimeFormatter.ofPattern("HH:mm")
        val minutes = { ms: Long -> Math.round(ms / 6_000.0) / 10.0 }
        return Csv.text(
            listOf("date", "start", "end_date", "end", "from", "to", "purpose", "vehicle", "passenger", "tags", unit, "time_min", "moving_min", "parked_min", "not_measured_min"),
            rows.sortedBy { it.start }.asSequence().map { r ->
                val a = Instant.ofEpochMilli(r.start).atZone(zone)
                val b = Instant.ofEpochMilli(r.end).atZone(zone)
                listOf(
                    a.toLocalDate(), a.format(time), b.toLocalDate(), b.format(time), r.from, r.to, r.purpose.ifBlank { null }, r.vehicle, if (r.passenger) "yes" else "no",
                    r.tags.joinToString(", ").ifEmpty { null }, Math.round(r.distanceM / (if (miles) 1609.344 else 1000.0) * 1000) / 1000.0,
                    minutes(r.driveMs), minutes(r.movingMs), minutes(r.parkedMs), minutes(r.gapMs),
                )
            },
        )
    }
}
