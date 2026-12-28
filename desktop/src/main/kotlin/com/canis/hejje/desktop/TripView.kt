package com.canis.hejje.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.canis.hejje.R
import com.canis.hejje.domain.BackupZone
import com.canis.hejje.domain.Formatter
import com.canis.hejje.domain.Gpx
import com.canis.hejje.domain.HardEvent
import com.canis.hejje.domain.HardEvents
import com.canis.hejje.domain.Insights
import com.canis.hejje.domain.Places
import com.canis.hejje.domain.Segment
import com.canis.hejje.domain.StatsCalculator
import com.canis.hejje.domain.Timeline
import com.canis.hejje.domain.TimelineEntry
import com.canis.hejje.domain.TripStats
import com.canis.hejje.engine.EngineTrip
import com.canis.hejje.engine.EngineVoice
import com.canis.hejje.obd.IntakeTrend
import com.canis.hejje.obd.ObdStats
import com.canis.hejje.ui.LocalPlaces
import com.canis.hejje.ui.ObdFormat
import com.canis.hejje.ui.components.EmptyState
import com.canis.hejje.ui.components.HejjeCard
import com.canis.hejje.ui.components.HejjeIcons
import com.canis.hejje.ui.components.LocalContainer
import com.canis.hejje.ui.components.LocalUndo
import com.canis.hejje.ui.components.PullSheet
import com.canis.hejje.ui.components.ScreenPadding
import com.canis.hejje.ui.components.SheetPage
import com.canis.hejje.ui.components.StatRow
import com.canis.hejje.ui.components.StatTile
import com.canis.hejje.ui.components.VehicleChooser
import com.canis.hejje.ui.components.VehicleLabel
import com.canis.hejje.ui.components.rememberPullSheet
import com.canis.hejje.ui.detail.ChartSeries
import com.canis.hejje.ui.detail.IntakeSection
import com.canis.hejje.ui.detail.ObdSections
import com.canis.hejje.ui.detail.RouteSection
import com.canis.hejje.ui.detail.StyleSection
import com.canis.hejje.ui.detail.TimeSection
import com.canis.hejje.ui.detail.TripElevation
import com.canis.hejje.ui.detail.TripSpeed
import com.canis.hejje.ui.detail.TripTimeline
import com.canis.hejje.ui.detail.cruisingText
import com.canis.hejje.ui.engine.EngineRest
import com.canis.hejje.ui.engine.MoodGraph
import com.canis.hejje.ui.map.MapButton
import com.canis.hejje.ui.map.MapCentre
import com.canis.hejje.ui.map.MapEdge
import com.canis.hejje.ui.map.MapFrame
import com.canis.hejje.ui.map.MapMarker
import com.canis.hejje.ui.map.MapRoute
import com.canis.hejje.ui.map.OverlayButton
import com.canis.hejje.ui.rememberFormatter
import com.canis.hejje.ui.theme.LocalPalette
import com.canis.hejje.ui.trips.tripTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

/** All a trip's page shows, worked out once off the main thread, as the Android app does it. */
private class Opened(
    val page: TripPage, val stats: TripStats, val chart: ChartSeries, val timeline: List<TimelineEntry>, val obd: ObdStats?, val routes: List<MapRoute>, val markers: List<MapMarker>,
    val events: List<HardEvent>, val engine: EngineTrip?, val intake: FloatArray, val source: String,
) {
    companion object {
        fun of(lib: Library, id: String, settings: com.canis.hejje.data.SettingsData): Opened? {
            val p = lib.open(id) ?: return null
            val car = settings.car(p.row.vehicle)
            val stats = StatsCalculator.compute(p.segments, p.vehicle)
            val chart = ChartSeries.of(p.segments)
            val obd = ObdStats.compute(p.segments, car.rpmLimit, car.rpmTop)
            val routes = p.segments.map { s: Segment -> MapRoute.of(s.data.route, s.data.obd?.takeIf { it.hasFuel }?.economyAround(s.data.profile), s.data.profile.stepMs, car.fuelScale, s.start) }.filter { it.size > 0 }
            val markers = listOfNotNull(routes.firstOrNull()?.let { MapMarker(it.lat.first(), it.lon.first(), 0) }) + stats.stops.map { MapMarker(it.lat, it.lon, 2) } +
                listOfNotNull(routes.lastOrNull()?.let { MapMarker(it.lat.last(), it.lon.last(), 1) })
            return Opened(
                p, stats, chart, Timeline.of(p.segments, stats.stops), obd.takeUnless { p.row.passenger }, routes, markers,
                if (p.row.passenger || p.vehicle.unset) emptyList() else HardEvents.of(p.segments, p.vehicle), EngineTrip.of(p.segments, obd, car.maxRpm),
                if (obd == null) FloatArray(0) else runCatching { IntakeTrend.of(lib.raw(id), chart.times, chart.spanMs) }.getOrDefault(FloatArray(0)), lib.deviceName(p.row.source),
            )
        }
    }
}

/** The Android app's trip page: its map, and over it the sheet with the same sections in the same order. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TripView(desk: Desk, state: Desk.State, id: String, onBack: (() -> Unit)?, go: (String) -> Unit) {
    val container = LocalContainer.current
    val settings by container.settings.data.collectAsState()
    val f = rememberFormatter(settings.miles)
    val lib = desk.library
    val read by loaded(lib, id, state.version, settings.vehicles) { Opened.of(lib, id, settings) ?: false }
    val known by loaded(lib, state.version) { lib.tags() }
    val o = when (val r = read) {
        null -> { Box(Modifier.fillMaxSize().background(LocalPalette.current.mapBackground), Alignment.Center) { CircularProgressIndicator() }; return }
        is Opened -> r
        else -> { Box(Modifier.fillMaxSize(), Alignment.Center) { EmptyState("The drive of this trip has not come in yet. Sync again.") }; return }
    }
    val work = rememberCoroutineScope()
    val undo = LocalUndo.current
    val places = LocalPlaces.current
    val palette = LocalPalette.current
    val colors = MaterialTheme.colorScheme
    val small = MaterialTheme.typography.titleMedium
    // Edits outlive the page: another trip may be opened before they are written.
    fun edit(change: (Library) -> Unit) = container.scope.launch(Dispatchers.IO) { change(lib); desk.changed() }
    val trip = o.page.row.trip
    val vehicle = o.page.vehicle
    val title = tripTitle(trip, f, places)
    val sheet = rememberPullSheet()
    val list = rememberLazyListState()
    val centre = remember { MapCentre() }
    var selected by remember { mutableIntStateOf(-1) }
    var picked by remember { mutableStateOf<HardEvent?>(null) }
    var spot by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var focus by remember { mutableStateOf<List<Pair<Double, Double>>?>(null) }
    var choosing by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    var newTag by remember { mutableStateOf(false) }
    val hasFuel = o.obd?.fuel != null && o.routes.any { it.fuel != null }
    val byFuel = hasFuel && settings.routeByFuel
    val bySpeed = !byFuel && settings.routeBySpeed
    val chart = o.chart
    val highlight = spot ?: chart.takeIf { selected in 0 until it.size }?.let { it.lat[selected] to it.lon[selected] }
    val pick: (Int) -> Unit = { selected = it; spot = null; picked = null }

    // A wheel has no moment of letting go: once it rests, the sheet goes on to the nearest of its heights.
    LaunchedEffect(sheet) {
        snapshotFlow { sheet.top }.collectLatest { top ->
            delay(160)
            val near = PullSheet.Stop.entries.minBy { abs(sheet.at(it) - top) }
            if (abs(sheet.at(near) - top) > 1f) sheet.go(near)
        }
    }

    SheetPage(
        sheet, list, onBack, centre,
        map = { frame ->
            TripMap(o.routes, Modifier.fillMaxSize(), bySpeed, byFuel, o.markers, highlight, stringResource(R.string.detail_map_description, title), focus, frame, centre)
            RouteColour(o, f, frame, byFuel, bySpeed, hasFuel, Modifier.align(Alignment.BottomStart)) { speed, fuel -> container.scope.launch { container.settings.update { it.copy(routeBySpeed = speed, routeByFuel = fuel) } } }
        },
        end = {
            var menu by remember { mutableStateOf(false) }
            Box {
                OverlayButton(HejjeIcons.More, stringResource(R.string.action_more)) { menu = true }
                DropdownMenu(menu, { menu = false }) {
                    @Composable fun entry(text: String, action: () -> Unit) = DropdownMenuItem({ Text(text) }, { menu = false; action() })
                    entry("Change the names of start and end") { naming = true }
                    entry("Save the end as a place") {
                        edit { it.savePlace(null, BackupZone(trip.endPlace?.substringBefore(", ") ?: "New place", trip.endLat, trip.endLon, 150.0, hide = false)) }
                        undo.show("Saved. Name it in Settings › Places.")
                    }
                    entry(stringResource(R.string.detail_export_gpx)) {
                        val day = Insights.dayOf(trip.startTime, ZoneId.systemDefault())
                        val d = FileDialog(null as Frame?, "Save GPX", FileDialog.SAVE).apply { file = "hejje-$day-${f.time(trip.startTime).replace(":", "")}.gpx"; isVisible = true }
                        d.file?.let { name ->
                            work.launch(Dispatchers.IO) {
                                // As on the phone: private places are cut out.
                                val ok = runCatching { File(d.directory, name).writeText(Gpx.write(title, "Hejje", Gpx.pointsOf(o.page.segments, Places.zones(places)))) }.isSuccess
                                undo.show(if (ok) "Saved to $name" else "Could not write $name")
                            }
                        }
                    }
                }
            }
        },
        more = R.string.sheet_more, backLeaves = true,
        head = {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Text(
                    f.dayLabel(dayOf(trip.startTime), LocalDate.now()) + "  ·  " + f.time(trip.startTime) + " – " + f.time(trip.endTime) + "  ·  " + o.source,
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                )
                VehicleLabel(vehicle, trip.passenger) { choosing = true }
            }
        },
    ) {
        item(key = "figures") {
            StatRow {
                StatTile(stringResource(R.string.stat_distance), f.distance(trip.distanceM), Modifier.weight(1f), small)
                StatTile(stringResource(R.string.stat_total_time), f.duration(trip.totalMs), Modifier.weight(1f), small)
                StatTile(stringResource(R.string.stat_moving), f.duration(trip.movingMs), Modifier.weight(1f), small)
            }
            StatRow {
                StatTile(stringResource(R.string.stat_avg_speed), f.speed(trip.avgMovingSpeed), Modifier.weight(1f), small)
                StatTile(stringResource(R.string.stat_cruising), cruisingText(trip.cruising, f), Modifier.weight(1f), small)
                StatTile(stringResource(R.string.stat_max_speed), f.speed(trip.maxSpeed), Modifier.weight(1f), small)
            }
        }
        o.page.twin?.let { other ->
            item(key = "twin") {
                HejjeCard(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Text("Also recorded by ${lib.deviceName(other.source)}. ${if (o.page.row.twin != null) "That one" else "This one"} counts in the totals; both are kept.", style = MaterialTheme.typography.bodyMedium)
                    Row {
                        TextButton({ go(other.id) }) { Text("Show the other", color = palette.accentText) }
                        TextButton({ edit { it.setSeparate(id, true) } }) { Text("Two different drives", color = palette.accentText) }
                    }
                }
            }
        }
        item(key = "tags") {
            FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (t in (known.orEmpty() + o.page.row.tags).distinctBy { it.lowercase() }) { val on = o.page.row.tags.any { it.equals(t, true) }; Chip(on, t) { edit { it.setTag(id, t, !on) } } }
                FilterChip(false, { newTag = true }, { Text(stringResource(R.string.detail_new_tag)) }, leadingIcon = { Icon(HejjeIcons.Plus, null, Modifier.size(16.dp)) })
            }
        }
        item(key = "note") {
            var note by remember { mutableStateOf(trip.note) }
            // What was given to the library last. It saves by itself, a moment after the last letter.
            var given by remember { mutableStateOf(trip.note) }
            var typing by remember { mutableStateOf(false) }
            fun save() { if (note != given) { given = note; val text = note; edit { it.setNote(id, text) } } }
            // Changed on another device while this page is open.
            LaunchedEffect(trip.note, typing) { if (!typing && note == given) { note = trip.note; given = trip.note } }
            LaunchedEffect(note) { delay(600); save() }
            DisposableEffect(Unit) { onDispose { save() } }
            OutlinedTextField(note, { note = it }, Modifier.onFocusChanged { typing = it.isFocused; if (!it.isFocused) save() }.fillMaxWidth().padding(top = 12.dp), placeholder = { Text(stringResource(R.string.detail_note_hint)) }, minLines = 1, maxLines = 6)
        }
        item(key = "timeline") {
            TimeSection(o.stats, f) {
                if (o.timeline.size > 2) {
                    Spacer(Modifier.height(8.dp))
                    TripTimeline(o.timeline, emptyMap(), trip.startPlace, trip.endPlace, f) { points, at, _ -> focus = points; spot = at }
                }
            }
        }
        item(key = "speed") { TripSpeed(o.stats, chart, selected, pick, f, stringResource(R.string.detail_chart_description, f.speed(trip.avgMovingSpeed), f.speed(trip.maxSpeed))) }
        item(key = "elevation") { TripElevation(o.stats, chart, selected, pick, trip.baro, f) }
        item(key = "style") {
            StyleSection(
                o.stats, f, o.events, picked,
                onPick = { e ->
                    picked = e; spot = e?.let { it.lat to it.lon }; focus = e?.let { listOf(it.lat to it.lon) }
                    if (e != null && chart.size > 0) selected = chart.times.indices.minBy { abs(chart.times[it] - e.at) }
                },
                cursorAt = chart.times.getOrNull(selected), passenger = trip.passenger, unset = vehicle.unset,
            )
        }
        if (o.obd != null) item(key = "obd") { ObdSections(o.obd, f) { IntakeSection(o.intake, selected, pick) } }
        item(key = "route") { RouteSection(o.stats.shape, f) }
        if (o.engine != null && o.obd != null && settings.showEngine) item(key = "engine") {
            val context = LocalContext.current
            val lines = remember(o, f) { EngineVoice.trip(context, o.engine, f) }
            EngineRest(o.engine.main, lines) {
                MoodGraph(o.engine, f) { run ->
                    if (run == null) { focus = null; spot = null; return@MoodGraph }
                    val points = chart.times.indices.filter { chart.times[it] in run.from..run.to }.map { chart.lat[it] to chart.lon[it] }
                    if (chart.size > 0) selected = chart.times.indices.minBy { abs(chart.times[it] - (run.from + run.to) / 2) }
                    focus = points.ifEmpty { listOf(chart.lat[selected] to chart.lon[selected]) }; spot = points.getOrNull(points.size / 2)
                }
            }
        }
    }

    if (choosing) VehicleChooser(settings.vehicles, settings.vehicle(trip.vehicleId).id, trip.passenger, onDone = { v, passenger -> choosing = false; edit { it.setVehicle(id, v, passenger) } }, onDismiss = { choosing = false })
    if (newTag) {
        var name by remember { mutableStateOf("") }
        Ask(stringResource(R.string.detail_new_tag), stringResource(R.string.action_add), name.isNotBlank(), { newTag = false }, { edit { it.setTag(id, name, true) } }) {
            OutlinedTextField(name, { name = it.take(24) }, singleLine = true, placeholder = { Text(stringResource(R.string.detail_tag_name)) })
        }
    }
    if (naming) {
        var from by remember { mutableStateOf(trip.startPlace.orEmpty()) }
        var to by remember { mutableStateOf(trip.endPlace.orEmpty()) }
        Ask("Start and end", stringResource(R.string.action_save), from.isNotBlank() || to.isNotBlank(), { naming = false }, { edit { it.setPlaces(id, from, to) } }) {
            OutlinedTextField(from, { from = it }, singleLine = true, label = { Text("From") })
            OutlinedTextField(to, { to = it }, singleLine = true, label = { Text("To") })
        }
    }
}

/** A small question with one thing to do. */
@Composable
internal fun Ask(title: String, yes: String, ready: Boolean, close: () -> Unit, done: () -> Unit, content: @Composable () -> Unit) = AlertDialog(
    close, { TextButton({ done(); close() }, enabled = ready) { Text(yes, color = LocalPalette.current.accentText) } }, title = { Text(title, style = MaterialTheme.typography.titleMedium) },
    dismissButton = { TextButton(close) { Text(stringResource(R.string.action_cancel), color = MaterialTheme.colorScheme.onSurfaceVariant) } },
    text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { content() } },
)

/** What the route's colour says, and its scale; a click changes it: speed, fuel economy, plain. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RouteColour(o: Opened, f: Formatter, frame: MapFrame, byFuel: Boolean, bySpeed: Boolean, hasFuel: Boolean, modifier: Modifier, set: (speed: Boolean, fuel: Boolean) -> Unit) {
    val palette = LocalPalette.current
    val back = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.94f)
    Row(modifier.padding(start = ScreenPadding, end = ScreenPadding + MapButton, bottom = MapEdge + 8.dp + frame.cover / 2), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Surface({ if (byFuel) set(false, false) else if (bySpeed) set(hasFuel, hasFuel) else set(true, false) }, shape = CircleShape, color = back) {
            Text(stringResource(if (byFuel) R.string.detail_colour_fuel else if (bySpeed) R.string.detail_colour_speed else R.string.detail_colour_plain), Modifier.padding(horizontal = 12.dp, vertical = 8.dp), style = MaterialTheme.typography.labelMedium)
        }
        if (byFuel || bySpeed) {
            val scale = o.routes.first().fuelScale
            val (from, to) = if (byFuel) ObdFormat.scaleEnds(scale.frugal, scale.thirsty, o.obd?.fuelUnit ?: "L", f.miles) else "0" to f.speed(120f / 3.6f)
            Surface(shape = CircleShape, color = back) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(from, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Box(Modifier.padding(horizontal = 5.dp).width(32.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Brush.horizontalGradient(if (byFuel) palette.fuelRamp else palette.speedRamp)))
                    Text(to, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
