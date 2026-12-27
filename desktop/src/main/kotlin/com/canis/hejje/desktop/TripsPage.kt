package com.canis.hejje.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.canis.hejje.domain.BackupZone
import com.canis.hejje.domain.Formatter
import com.canis.hejje.domain.Segment
import com.canis.hejje.domain.StatsCalculator
import com.canis.hejje.domain.Vehicle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DAY = DateTimeFormatter.ofPattern("EEE d MMM yyyy")
fun dayOf(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()
private fun title(t: TripRow) = listOfNotNull(t.from, t.to).distinct().joinToString(" to ").ifEmpty { "Drive" }

@Composable
fun TripsPage(desk: Desk, state: Desk.State, tiles: Tiles?, fmt: Formatter, keys: Keys, searches: Int, first: String?, connect: () -> Unit) {
    var filter by remember { mutableStateOf(Filter()) }
    var chosen by remember { mutableStateOf(first) }
    val rows = remember { mutableStateListOf<TripRow>() }
    var total by remember { mutableStateOf<Int?>(null) }
    val list = rememberLazyListState()
    val focus = remember { FocusRequester() }
    val lib = desk.library
    LaunchedEffect(searches) { if (searches > 0) focus.requestFocus() }
    LaunchedEffect(filter, state.version) {
        // Typing is one search, not one for each letter.
        if (total != null) delay(120)
        val (n, page) = withContext(Dispatchers.IO) { lib.count(filter) to lib.trips(filter, maxOf(Library.PAGE, rows.size)) }
        total = n; rows.clear(); rows += page
        if (chosen == null || page.none { it.id == chosen }) chosen = chosen?.takeIf { first == it } ?: page.firstOrNull()?.id
    }
    LaunchedEffect(filter) {
        var asked = 0
        snapshotFlow { (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) to rows.size }.collect { (last, size) ->
            if (size >= Library.PAGE && last > size - 20 && size > asked && size < (total ?: 0)) {
                asked = size
                val more = withContext(Dispatchers.IO) { lib.trips(filter, Library.PAGE, size) }
                val known = rows.mapTo(HashSet()) { it.id }
                rows += more.filter { it.id !in known }
            }
        }
    }
    val scope = rememberCoroutineScope()
    keys.step = { d ->
        val i = rows.indexOfFirst { it.id == chosen } + d
        if (i in rows.indices) { chosen = rows[i].id; scope.launch { list.animateScrollToItem((i - 2).coerceAtLeast(0)) } }
        true
    }
    if (total == 0 && filter == Filter()) {
        if (state.busy != null) Loading()
        else if (!state.connected) Nothing("No trips yet", "Connect the GitHub repository your phones back up to. The trips are then copied here, and stay here also without a network.", "Connect", connect)
        else Nothing("No trips yet", state.error ?: "The repository has none. Back up from a phone first, then sync.")
        return
    }
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.width(380.dp).fillMaxHeight().padding(top = 24.dp), Arrangement.spacedBy(8.dp)) {
            Filters(desk, state, filter, focus, Modifier.padding(horizontal = 24.dp)) { filter = it }
            Text(total?.let { "%,d ${if (it == 1) "trip" else "trips"}".format(it) } ?: "", Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Box(Modifier.weight(1f)) {
                if (total == null) Loading() else if (rows.isEmpty()) Nothing("Nothing found", "No trip fits this search and these filters.", "Clear") { filter = Filter() }
                LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), list) {
                    itemsIndexed(rows, key = { _, t -> t.id }) { i, t ->
                        val day = dayOf(t.start)
                        if (i == 0 || dayOf(rows[i - 1].start) != day) Text(day.format(DAY), Modifier.padding(start = 8.dp, top = 16.dp, bottom = 8.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TripLine(t, t.id == chosen, fmt) { chosen = t.id }
                    }
                }
                VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
        }
        Box(Modifier.weight(1f).fillMaxHeight()) { chosen?.let { TripDetail(desk, state, it, tiles, fmt) { id -> chosen = id } } }
    }
}

@Composable
private fun TripLine(t: TripRow, on: Boolean, fmt: Formatter, click: () -> Unit) {
    val palette = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (on) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.background).selectable(on) { click() }.padding(8.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(palette.mapBackground).padding(8.dp)) {
            val n = t.line.size / 2
            if (n < 2) return@Canvas
            val k = kotlin.math.cos(Math.toRadians(t.line[0]))
            val la = (0 until n).map { -t.line[it * 2] }; val lo = (0 until n).map { t.line[it * 2 + 1] * k }
            val span = maxOf(la.max() - la.min(), lo.max() - lo.min()).coerceAtLeast(1e-6)
            val dx = (size.width - (lo.max() - lo.min()) / span * size.width) / 2; val dy = (size.height - (la.max() - la.min()) / span * size.height) / 2
            val p = Path()
            for (i in 0 until n) { val x = ((lo[i] - lo.min()) / span * size.width + dx).toFloat(); val y = ((la[i] - la.min()) / span * size.height + dy).toFloat(); if (i == 0) p.moveTo(x, y) else p.lineTo(x, y) }
            drawPath(p, palette.accent, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
        }
        Column(Modifier.weight(1f)) {
            Text(title(t), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${fmt.time(t.start)}  ·  ${fmt.distance(t.distanceM)}  ·  ${fmt.duration(t.end - t.start)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            val more = listOfNotNull(if (t.twin != null) "Also recorded by another device" else null, t.tags.joinToString(", ").ifEmpty { null }, t.note.ifEmpty { null })
            if (more.isNotEmpty()) Text(more.joinToString("  ·  "), style = MaterialTheme.typography.bodySmall, color = palette.accentText, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A chip that opens a list to choose one from. */
@Composable
private fun <T> Choice(label: String, now: T?, all: List<Pair<T, String>>, pick: (T?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(now != null, { open = true }, { Text(all.firstOrNull { it.first == now }?.second ?: label, maxLines = 1) })
        DropdownMenu(open, { open = false }) {
            if (now != null) DropdownMenuItem({ Text("Any") }, { pick(null); open = false })
            if (all.isEmpty()) DropdownMenuItem({ Text("None yet") }, { open = false }, enabled = false)
            for ((v, name) in all) DropdownMenuItem({ Text(name) }, { pick(v); open = false })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Filters(desk: Desk, state: Desk.State, f: Filter, focus: FocusRequester, modifier: Modifier, change: (Filter) -> Unit) {
    val lib = desk.library
    val lists by loaded(lib, state.version) { Triple(lib.devices().filter { it.trips > 0 }.map { it.id to it.name }, lib.tags().map { it to it }, lib.places().map { it.id to it.zone.name }) }
    var dates by remember { mutableStateOf(false) }
    Column(modifier, Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(f.text, { change(f.copy(text = it)) }, Modifier.fillMaxWidth().focusRequester(focus), placeholder = { Text("Search places, notes, tags") }, singleLine = true, shape = RoundedCornerShape(24.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(f.from != null || f.to != null, { dates = !dates }, { Text(if (f.from == null && f.to == null) "Dates" else "${f.from ?: "…"} to ${f.to ?: "…"}") })
            Choice("Place", f.place, lists?.third.orEmpty()) { change(f.copy(place = it)) }
            Choice("Tag", f.tag, lists?.second.orEmpty()) { change(f.copy(tag = it)) }
            Choice("Device", f.device, lists?.first.orEmpty()) { change(f.copy(device = it)) }
        }
        if (dates) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DateField("From", f.from, Modifier.weight(1f)) { change(f.copy(from = it)) }
            DateField("To", f.to, Modifier.weight(1f)) { change(f.copy(to = it)) }
        }
    }
}

@Composable
private fun DateField(label: String, now: LocalDate?, modifier: Modifier, set: (LocalDate?) -> Unit) {
    var text by remember(now) { mutableStateOf(now?.toString().orEmpty()) }
    val date = runCatching { LocalDate.parse(text.trim()) }.getOrNull()
    OutlinedTextField(text, { text = it; if (it.isBlank()) set(null) else runCatching { LocalDate.parse(it.trim()) }.getOrNull()?.let(set) }, modifier, label = { Text(label) }, placeholder = { Text("2026-12-31") }, singleLine = true, isError = text.isNotBlank() && date == null)
}

/** Each window's value over the whole trip, segments one after the other. */
private fun series(segs: List<Segment>, read: (Segment, Int) -> Float): FloatArray = segs.flatMap { s -> List(s.data.profile.size) { read(s, it) } }.toFloatArray()

private class Figures(val page: TripPage, val stats: com.canis.hejje.domain.TripStats, val speed: FloatArray, val height: FloatArray, val coolant: FloatArray, val step: Int)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TripDetail(desk: Desk, state: Desk.State, id: String, tiles: Tiles?, fmt: Formatter, go: (String) -> Unit) {
    val lib = desk.library
    val read by loaded(lib, id, state.version) {
        lib.open(id)?.let { p ->
            val k = if (fmt.miles) 2.236936f else 3.6f
            Figures(
                p, StatsCalculator.compute(p.segments, p.vehicle), series(p.segments) { s, i -> minOf(s.data.profile.speed(i), s.data.profile.vmax[i]) * k }, series(p.segments) { s, i -> s.data.profile.alt.getOrElse(i) { Float.NaN } * if (fmt.miles) 3.28084f else 1f },
                series(p.segments) { s, i -> s.data.obd?.coolant?.getOrNull(i) ?: Float.NaN }, p.segments.first().data.profile.stepMs,
            )
        } ?: false
    }
    val f = read
    if (f == null) { Loading(); return }
    if (f !is Figures) { Nothing("This trip is not complete yet", "Its drive has not come in. Sync again."); return }
    val t = f.page.row
    val s = f.stats
    val work = rememberCoroutineScope()
    fun edit(change: (Library) -> Unit) = work.launch(Dispatchers.IO) { change(lib); desk.changed() }
    val palette = LocalPalette.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(28.dp)) {
        Column {
            Text(title(t), style = MaterialTheme.typography.titleLarge)
            Note("${dayOf(t.start).format(DAY)}, ${fmt.time(t.start)} to ${fmt.time(t.end)}  ·  ${f.page.vehicle.name.ifBlank { "Vehicle not named" }}${if (t.passenger) ", as a passenger" else ""}  ·  ${lib.deviceName(t.source)}")
        }
        TripMap(f.page.segments, tiles, Modifier.fillMaxWidth().height(380.dp).clip(RoundedCornerShape(16.dp)))
        f.page.twin?.let { other ->
            Section(null) {
                Text(if (t.twin != null) "Also recorded by ${lib.deviceName(other.source)}. That one counts in the totals; both are kept." else "Also recorded by ${lib.deviceName(other.source)}. This one counts in the totals; both are kept.", style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { TextButton({ go(other.id) }) { Text("Show the other") }; TextButton({ edit { it.setSeparate(id, true) } }) { Text("Two different drives") } }
            }
        }
        Stats(
            "Distance" to fmt.distance(s.distanceM), "Total time" to fmt.duration(s.totalMs), "Moving" to fmt.duration(s.movingMs),
            "Average" to fmt.speed(s.avgMovingSpeed), "Top speed" to fmt.speed(s.maxSpeed), "Stops" to s.stops.size.toString(),
        )
        Editing(desk, state, f.page, ::edit)
        Section("Speed and height") {
            LineChart("Speed", f.speed, f.step, fmt.speedUnit, palette.accent)
            LineChart("Height", f.height, f.step, fmt.heightUnit, MaterialTheme.colorScheme.tertiary, zero = false)
        }
        f.page.obd?.let { o ->
            Section("Engine") {
                fun n(v: Float?, d: Int, unit: String) = if (v == null || v.isNaN()) "–" else "%.${d}f %s".format(v, unit).trim()
                Stats(
                    "Fuel" to n(o.fuel, 1, o.fuelUnit), "Economy" to (o.economy?.let { if (it.isNaN()) "–" else if (fmt.miles) "%.1f mi/%s".format(it * 0.621371f, o.fuelUnit) else "%.1f km/%s".format(it, o.fuelUnit) } ?: "–"),
                    "Highest RPM" to n(o.rpmMax, 0, ""), "Idling" to (o.idleMs?.let(fmt::duration) ?: "–"), "Hottest" to n(o.coolantMax, 0, "°C"),
                )
                LineChart("RPM", o.rpmSeries, o.stepMs, "rpm", palette.brake)
                LineChart("Coolant", f.coolant, f.step, "°C", palette.speedRamp[2], zero = false)
                LineChart("Fuel per hour", o.fuelSeries, o.stepMs, "${o.fuelUnit}/h", palette.speedRamp[1])
                if (o.mil) Note("The check engine light was on. ${o.codes.joinToString(", ")}", error = true)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Editing(desk: Desk, state: Desk.State, p: TripPage, edit: ((Library) -> Unit) -> Unit) {
    val lib = desk.library
    val t = p.row
    val known by loaded(lib, state.version) { lib.tags() to lib.vehicles() }
    var note by remember(t.id, t.note) { mutableStateOf(t.note) }
    var from by remember(t.id, t.from) { mutableStateOf(t.from.orEmpty()) }
    var to by remember(t.id, t.to) { mutableStateOf(t.to.orEmpty()) }
    var tag by remember(t.id) { mutableStateOf("") }
    Section("Tags and note") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (x in (t.tags + known?.first.orEmpty()).distinctBy { it.lowercase() }) { val on = t.tags.any { it.equals(x, true) }; InputChip(on, { edit { it.setTag(t.id, x, !on) } }, { Text(x) }) }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            OutlinedTextField(tag, { tag = it }, Modifier.width(240.dp), label = { Text("New tag") }, singleLine = true)
            TextButton({ val x = tag; tag = ""; edit { it.setTag(t.id, x, true) } }, enabled = tag.isNotBlank()) { Text("Add") }
        }
        OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text("Note") }, minLines = 2)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
            OutlinedTextField(from, { from = it }, Modifier.weight(1f), label = { Text("From") }, singleLine = true)
            OutlinedTextField(to, { to = it }, Modifier.weight(1f), label = { Text("To") }, singleLine = true)
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Choice("Vehicle", t.vehicle ?: Vehicle.FIRST_ID, known?.second.orEmpty().map { it.id to it.name.ifBlank { "Vehicle ${it.id}" } }) { v -> if (v != null) edit { it.setVehicle(t.id, v, t.passenger) } }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(t.passenger, { on -> edit { it.setVehicle(t.id, t.vehicle, on) } }); Text("As a passenger", style = MaterialTheme.typography.bodyMedium) }
        }
        val changed = note != t.note || from != t.from.orEmpty() || to != t.to.orEmpty()
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            androidx.compose.material3.Button({ edit { l -> if (note != t.note) l.setNote(t.id, note); l.setPlaces(t.id, from, to) } }, enabled = changed) { Text("Save") }
            TextButton({ note = t.note; from = t.from.orEmpty(); to = t.to.orEmpty() }, enabled = changed) { Text("Discard") }
            TextButton({ edit { it.savePlace(null, BackupZone(t.to ?: "New place", t.endLat, t.endLon, 150.0, hide = false)) } }) { Text("Save the end as a place") }
        }
    }
}
