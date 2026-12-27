package com.canis.hejje.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.canis.hejje.domain.Formatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val WHEN = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm")
private fun at(ms: Long) = if (ms <= 0) "Never" else Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(WHEN)

@Composable
fun InsightsPage(desk: Desk, state: Desk.State, fmt: Formatter) {
    val lib = desk.library
    var device by remember { mutableStateOf<String?>(null) }
    val read by loaded(lib, state.version, device) { Triple(lib.months(device), lib.byVehicle(), lib.devices().filter { it.trips > 0 }) to (lib.vehicles().associate { it.id.toString() to it.name } to lib.twins) }
    val (all, names) = read ?: return Loading()
    val (months, cars, devices) = all
    if (devices.isEmpty()) { Nothing("Nothing to add up yet", "Figures appear here once there are trips."); return }
    Sheet("Insights") {
        if (devices.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(device == null, { device = null }, { Text("All devices") })
            for (d in devices) FilterChip(device == d.id, { device = d.id }, { Text(d.name) })
        }
        fun sum(l: List<Total>) = Total("", l.sumOf { it.trips }, l.sumOf { it.distanceM }, l.sumOf { it.movingMs }, l.sumOf { it.fuel }, l.sumOf { it.fuelM }, l.sumOf { it.hard })
        val s = sum(months)
        fun economy(t: Total) = if (t.fuel <= 0) "–" else if (fmt.miles) "%.1f mi/L".format(t.fuelM / 1609.344 / t.fuel) else "%.1f km/L".format(t.fuelM / 1000 / t.fuel)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
            Stat("Trips", "%,d".format(s.trips), Modifier.weight(1f)); Stat("Distance", fmt.distance(s.distanceM), Modifier.weight(1f)); Stat("Driving", fmt.duration(s.movingMs), Modifier.weight(1f)); Stat("Economy", economy(s), Modifier.weight(1f))
        }
        if (names.second > 0) Note("${names.second} ${if (names.second == 1) "drive was" else "drives were"} recorded by two devices. Each counts once.")
        // Every month between the first and the last: one without a drive is a real zero.
        val by = months.associateBy { it.key }
        val span = generateSequence(java.time.YearMonth.parse(months.first().key)) { it.plusMonths(1) }.takeWhile { it <= java.time.YearMonth.parse(months.last().key) }.map { it.toString() }.toList()
        Section("Each month") {
            BarChart("Distance", span.map { m -> Bar(m, by[m]?.distanceM ?: 0.0, fmt.distance(by[m]?.distanceM ?: 0.0)) })
            BarChart("Trips", span.map { m -> Bar(m, (by[m]?.trips ?: 0).toDouble(), "${by[m]?.trips ?: 0}") })
            if (s.fuel > 0) BarChart("Economy", months.filter { it.fuel > 0 }.map { Bar(it.key, it.fuelM / it.fuel, economy(it)) })
        }
        Section("Vehicles") {
            for (c in cars.sortedByDescending { it.distanceM }) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
                Text(names.first[c.key.ifEmpty { "1" }]?.ifBlank { null } ?: if (c.key == "0") "Not known" else "Vehicle ${c.key.ifEmpty { "1" }}", Modifier.weight(2f), style = MaterialTheme.typography.bodyMedium)
                Text("%,d trips".format(c.trips), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Text(fmt.distance(c.distanceM), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Text(economy(c), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
fun PlacesPage(desk: Desk, state: Desk.State, fmt: Formatter) {
    val lib = desk.library
    val scope = rememberCoroutineScope()
    val places by loaded(lib, state.version) { lib.places() }
    var deleting by remember { mutableStateOf<Place?>(null) }
    val list = places ?: return Loading()
    if (list.isEmpty()) { Nothing("No places yet", "Save one from a trip: open it and choose Save the end as a place."); return }
    fun edit(change: (Library) -> Unit) = scope.launch(Dispatchers.IO) { change(lib); desk.changed() }
    Sheet("Places") {
        for (p in list) Section(null) {
            var name by remember(p.id, p.zone.name) { mutableStateOf(p.zone.name) }
            var radius by remember(p.id, p.zone.radiusM) { mutableStateOf(p.zone.radiusM.toInt().toString()) }
            val metres = radius.toIntOrNull()?.takeIf { it in 30..5000 }
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                OutlinedTextField(name, { name = it }, Modifier.weight(1f), label = { Text("Name") }, singleLine = true)
                OutlinedTextField(radius, { radius = it }, Modifier.width(140.dp), label = { Text("Radius, metres") }, singleLine = true, isError = metres == null)
                Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(p.zone.hide, { on -> edit { it.savePlace(p.id, p.zone.copy(hide = on)) } }); Text("Hidden on shared maps", style = MaterialTheme.typography.bodyMedium) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ edit { it.savePlace(p.id, p.zone.copy(name = name.trim(), radiusM = metres!!.toDouble())) } }, enabled = metres != null && name.isNotBlank() && (name.trim() != p.zone.name || metres != p.zone.radiusM.toInt())) { Text("Save") }
                TextButton({ deleting = p }) { Text("Delete") }
            }
        }
    }
    deleting?.let { p ->
        AlertDialog({ deleting = null }, { TextButton({ edit { it.deletePlace(p.id) }; deleting = null }) { Text("Delete") } }, dismissButton = { TextButton({ deleting = null }) { Text("Keep") } }, title = { Text("Delete ${p.zone.name}?") }, text = { Text("The trips stay. Your phones ask before they delete it too.") })
    }
}

@Composable
fun BackupPage(desk: Desk, state: Desk.State, work: CoroutineScope, fmt: Formatter, connect: () -> Unit) {
    val lib = desk.library
    val prefs = desk.prefs.value
    val read by loaded(lib, state.version) { lib.devices() to lib.deleted().size }
    var asking by remember { mutableStateOf(false) }
    var told by remember { mutableStateOf<String?>(null) }
    Sheet("Backup") {
        Section("GitHub") {
            if (!state.connected) { Note("Not connected. What is here stays here."); Button(connect) { Text("Connect") } } else {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) { Stat("Last checked on GitHub", at(state.verified), Modifier.weight(1f)); Stat("Waiting to be sent", state.waiting.toString(), Modifier.weight(1f)); Stat("Trips to come", state.left.toString(), Modifier.weight(1f)) }
                state.error?.let { Note(it, error = !state.offline) }
                Note(prefs.repo)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ work.launch { desk.sync() } }, enabled = state.busy == null) { Text(state.busy?.let { "$it…" } ?: "Sync now") }
                    OutlinedButton({ asking = true }, enabled = state.busy == null) { Text("Restore from GitHub") }
                }
            }
        }
        Section("Devices") {
            for (d in read?.first.orEmpty()) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
                Text(d.name + if (d.here) " (this one)" else "", Modifier.weight(2f), style = MaterialTheme.typography.bodyMedium)
                Text(if (d.trips == 0) "No trips of its own" else "%,d trips".format(d.trips), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Text(if (d.lastTrip > 0) "Last drive ${dayOf(d.lastTrip)}" else d.app, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val gone = read?.second ?: 0
        if (gone > 0) Section("Deleted on a phone") {
            Note("$gone ${if (gone == 1) "trip was" else "trips were"} deleted on a phone and ${if (gone == 1) "is" else "are"} hidden here. What was recorded is kept.")
            OutlinedButton({ work.launch(Dispatchers.IO) { lib.deleted().forEach(lib::bringBack); desk.changed() } }) { Text("Bring them back everywhere") }
        }
        Section("As a table") {
            Note("All trips as a CSV file, for a spreadsheet.")
            told?.let { Note(it) }
            OutlinedButton({
                val d = FileDialog(null as Frame?, "Save trips", FileDialog.SAVE).apply { file = "hejje-trips.csv"; isVisible = true }
                val name = d.file
                if (name != null) work.launch(Dispatchers.IO) { told = runCatching { "%,d trips written to $name".format(desk.export(Filter(), File(d.directory, name))) }.getOrElse { "Could not write the file: ${it.message}" } }
            }) { Text("Export") }
        }
    }
    if (asking) AlertDialog(
        { asking = false }, { TextButton({ asking = false; work.launch { desk.restore() } }) { Text("Restore") } }, dismissButton = { TextButton({ asking = false }) { Text("Cancel") } },
        title = { Text("Restore from GitHub?") }, text = { Text("The library is made anew from the repository and checked. Only then does it take the place of the one here, which is kept beside it.") },
    )
}

@Composable
fun SettingsPage(desk: Desk, state: Desk.State, prefs: Prefs, work: CoroutineScope) {
    var repo by remember(prefs.repo) { mutableStateOf(prefs.repo) }
    var token by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    Sheet("Settings") {
        Section("GitHub backup") {
            Note("The private repository your phones back up to. Make a fine-grained token for that one repository, with read and write access to Contents and nothing else. It is kept in your keyring.")
            OutlinedTextField(repo, { repo = it }, Modifier.fillMaxWidth(), label = { Text("Repository, owner/name") }, singleLine = true)
            OutlinedTextField(token, { token = it }, Modifier.fillMaxWidth(), label = { Text(if (state.connected) "New token, if it changed" else "Token") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
            state.error?.let { Note(it, error = true) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ busy = true; val t = token; work.launch { if (desk.connect(repo, t)) { token = ""; desk.sync() }; busy = false } }, enabled = !busy && repo.isNotBlank() && (token.isNotBlank() || state.connected)) { Text(if (busy) "Checking…" else if (state.connected) "Connect again" else "Connect") }
                if (state.connected) TextButton({ work.launch { desk.disconnect() } }) { Text("Disconnect") }
            }
        }
        Section("Look") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf("As the system", "Light", "Dark").forEachIndexed { i, x -> FilterChip(prefs.theme == i, { desk.set { it.copy(theme = i) } }, { Text(x) }) } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FilterChip(!prefs.miles, { desk.set { it.copy(miles = false) } }, { Text("Kilometres") }); FilterChip(prefs.miles, { desk.set { it.copy(miles = true) } }, { Text("Miles") }) }
        }
        Section("Map") {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text("Map pictures from OpenStreetMap", style = MaterialTheme.typography.bodyMedium); Note("Its server sees which area you look at. Without them the drive is drawn on a plain ground.") }
                Switch(prefs.tiles, { on -> desk.set { it.copy(tiles = on) } })
            }
        }
        Section("Keyboard") { Note("Ctrl+1 to 5: pages   ·   Ctrl+F: search   ·   Ctrl+R: sync   ·   Page Up and Page Down: the trip before and after") }
    }
}
