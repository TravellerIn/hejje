package com.canis.hejje.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.canis.hejje.domain.Formatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Page(val title: String) { TRIPS("Trips"), INSIGHTS("Insights"), PLACES("Places"), BACKUP("Backup"), SETTINGS("Settings") }

/** Keyboard shortcuts: Ctrl+1 to 5 the pages, Ctrl+F search, Ctrl+R sync, Alt with the arrows the next trip. */
class Keys {
    var page: (Page) -> Unit = {}
    var search: () -> Unit = {}
    var sync: () -> Unit = {}
    var step: (Int) -> Boolean = { false }

    fun on(e: KeyEvent): Boolean {
        if (e.type != KeyEventType.KeyDown) return false
        if (e.isCtrlPressed) when (e.key) {
            Key.One -> page(Page.TRIPS); Key.Two -> page(Page.INSIGHTS); Key.Three -> page(Page.PLACES); Key.Four -> page(Page.BACKUP); Key.Five, Key.Comma -> page(Page.SETTINGS)
            Key.F -> search(); Key.R -> sync()
            else -> return false
        } else return when (e.key) { Key.PageDown -> step(1); Key.PageUp -> step(-1); else -> false }
        return true
    }
}

/** Reads off the main thread, again whenever [keys] change. Null: not read yet. */
@Composable
fun <T> loaded(vararg keys: Any?, read: () -> T): State<T?> = produceState<T?>(null, *keys) { value = withContext(Dispatchers.IO) { runCatching(read).getOrNull() } }

@Composable
fun App(desk: Desk, tiles: Tiles, work: CoroutineScope, keys: Keys, first: Page = Page.TRIPS, firstTrip: String? = null) {
    val state by desk.state.collectAsState()
    val prefs by desk.prefs.collectAsState()
    var page by remember { mutableStateOf(first) }
    var searches by remember { mutableIntStateOf(0) }
    val fmt = remember(prefs.miles) { Formatter(prefs.miles) }
    val sync = { work.launch { desk.sync() }; Unit }
    keys.page = { page = it }
    keys.search = { page = Page.TRIPS; searches++ }
    keys.sync = sync
    LaunchedEffect(prefs.repo) { while (prefs.repo.isNotEmpty()) { desk.sync(); delay(EVERY) } }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Row {
            Column(Modifier.width(190.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp), Arrangement.spacedBy(8.dp)) {
                Text("Hejje", Modifier.padding(start = 16.dp, top = 8.dp, bottom = 16.dp), style = MaterialTheme.typography.titleLarge, color = LocalPalette.current.accentText)
                for (p in Page.entries) {
                    val on = p == page
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(if (on) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer)
                            .selectable(on, role = Role.Tab) { page = p }.padding(horizontal = 16.dp, vertical = 8.dp),
                    ) { Text(p.title, style = MaterialTheme.typography.labelLarge, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, color = if (on) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface) }
                }
                Spacer(Modifier.weight(1f))
                Status(state, sync) { page = if (state.connected) Page.BACKUP else Page.SETTINGS }
            }
            Box(Modifier.weight(1f).fillMaxHeight()) {
                when (page) {
                    Page.TRIPS -> TripsPage(desk, state, tiles.takeIf { prefs.tiles }, fmt, keys, searches, firstTrip) { page = Page.SETTINGS }
                    Page.INSIGHTS -> InsightsPage(desk, state, fmt)
                    Page.PLACES -> PlacesPage(desk, state, fmt)
                    Page.BACKUP -> BackupPage(desk, state, work, fmt) { page = Page.SETTINGS }
                    Page.SETTINGS -> SettingsPage(desk, state, prefs, work)
                }
            }
        }
    }
}

private const val EVERY = 15 * 60_000L

/** The state of the backup in a few words, always there. */
@Composable
private fun Status(s: Desk.State, sync: () -> Unit, more: () -> Unit) {
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Backup") { more() }.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(
                when { !s.connected -> "Not connected"; s.busy != null -> s.busy + "…"; s.offline -> "Offline"; s.error != null -> "Needs a look"; s.waiting > 0 -> "${s.waiting} to send"; s.verified > 0 -> "Backed up"; else -> "Not synced yet" },
                style = MaterialTheme.typography.labelLarge, color = if (s.error != null && !s.offline) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            if (s.left > 0) Text("${s.left} trips to come", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (s.connected) TextButton(sync, enabled = s.busy == null, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp)) { Text("Sync now") }
    }
}

// ---- Shared pieces ----

/** A page that scrolls, with one edge for everything on it and 28 dp above every section. */
@Composable
fun Sheet(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp).widthIn(max = 920.dp), Arrangement.spacedBy(28.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        content()
    }
}

@Composable
fun Section(title: String?, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        if (title != null) Text(title, style = MaterialTheme.typography.titleMedium)
        Surface(Modifier.fillMaxWidth(), RoundedCornerShape(16.dp), MaterialTheme.colorScheme.surfaceContainerLow) { Column(Modifier.padding(16.dp), Arrangement.spacedBy(16.dp), content = content) }
    }
}

/** Figures side by side, on more lines when the window is narrow: never cut off. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun Stats(vararg s: Pair<String, String>) = androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Arrangement.spacedBy(16.dp)) {
    for ((label, value) in s) Stat(label, value, Modifier.widthIn(min = 124.dp).weight(1f))
}

@Composable
fun Stat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(value, style = MaterialTheme.typography.titleLarge, maxLines = 1)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Nothing to show, and what to do about it. */
@Composable
fun Nothing(title: String, text: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(Modifier.fillMaxSize().padding(24.dp), Arrangement.spacedBy(8.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(text, Modifier.widthIn(max = 420.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (action != null) { Spacer(Modifier.height(8.dp)); androidx.compose.material3.Button(onAction) { Text(action) } }
    }
}

@Composable
fun Loading() { Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator(Modifier.size(32.dp)) } }

@Composable
fun Note(text: String, error: Boolean = false) = Text(text, style = MaterialTheme.typography.bodyMedium, color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
