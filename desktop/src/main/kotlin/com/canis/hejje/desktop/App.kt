package com.canis.hejje.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.activity.compose.BackHandler
import com.canis.hejje.AppContainer
import com.canis.hejje.R
import com.canis.hejje.data.toPlace
import com.canis.hejje.domain.PeriodKind
import com.canis.hejje.ui.LocalPlaces
import com.canis.hejje.ui.components.HejjeIcons
import com.canis.hejje.ui.components.LocalContainer
import com.canis.hejje.ui.components.LocalGarage
import com.canis.hejje.ui.components.LocalUndo
import com.canis.hejje.ui.components.UndoHost
import com.canis.hejje.ui.insights.InsightsScreen
import com.canis.hejje.ui.insights.RoadsScreen
import com.canis.hejje.ui.settings.ZonesScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The three tabs of the Android app; the others open from Settings, as there. */
enum class Page { TRIPS, INSIGHTS, SETTINGS, DISPLAY, PLACES, BACKUP, ABOUT;
    val tab get() = if (this == TRIPS || this == INSIGHTS) this else SETTINGS
}

val LocalKeys = staticCompositionLocalOf { Keys() }

/** Ctrl+1 to 3 the tabs, Ctrl+F search, Ctrl+R sync, Page Up and Down the trip before and after, Ctrl with plus and minus the map, Escape back. */
class Keys {
    var page: (Page) -> Unit = {}
    var search: () -> Unit = {}
    var sync: () -> Unit = {}
    var step: (Int) -> Boolean = { false }
    var zoom: (Double) -> Unit = {}
    /** What Escape does; the last one goes first. */
    val back = ArrayList<() -> Unit>()

    fun on(e: KeyEvent): Boolean {
        if (e.type != KeyEventType.KeyDown) return false
        if (e.isCtrlPressed) when (e.key) {
            Key.One -> page(Page.TRIPS); Key.Two -> page(Page.INSIGHTS); Key.Three, Key.Comma -> page(Page.SETTINGS)
            Key.F -> search(); Key.R -> sync()
            Key.Plus, Key.Equals, Key.NumPadAdd -> zoom(1.0); Key.Minus, Key.NumPadSubtract -> zoom(-1.0)
            else -> return false
        } else return when (e.key) { Key.PageDown -> step(1); Key.PageUp -> step(-1); else -> false }
        return true
    }

    /** Escape, when no dialog or menu wanted it. */
    fun after(e: KeyEvent): Boolean = e.type == KeyEventType.KeyDown && e.key == Key.Escape && back.lastOrNull()?.let { it(); true } == true
}

/** Reads off the main thread, again whenever [keys] change. Null: not read yet. */
@Composable
fun <T> loaded(vararg keys: Any?, read: () -> T): State<T?> = produceState<T?>(null, *keys) { value = withContext(Dispatchers.IO) { runCatching(read).getOrNull() } }

/** The width of a phone, for the pages that are the phone's. */
private val PANE = 412.dp
/** From here there is room for a page and a trip beside each other. */
private val WIDE = 880.dp

private class Roads(val kind: PeriodKind, val back: Int, val who: String)

/**
 * The Android app on a desktop: its own pages, as wide as a phone, with the trip beside them. In a narrow window it is
 * the phone's app: one page at a time, the tabs at the bottom.
 */
@Composable
fun App(desk: Desk, tiles: Tiles, work: CoroutineScope, keys: Keys, first: Page = Page.TRIPS, firstTrip: String? = null) {
    val state by desk.state.collectAsState()
    val prefs by desk.prefs.collectAsState()
    val container = remember { AppContainer(desk, work) }
    val zones by remember { container.db.zones().observe() }.collectAsState(emptyList())
    val settings by container.settings.data.collectAsState()
    val scope = rememberCoroutineScope()
    val undoLabel = stringResource(R.string.action_undo)
    val undo = remember { UndoHost(SnackbarHostState(), scope, container.trips, undoLabel) }
    var page by remember { mutableStateOf(first) }
    var trip by remember { mutableStateOf(firstTrip) }
    var roads by remember { mutableStateOf<Roads?>(null) }
    val memory = remember { TripsMemory() }
    var searches by remember { mutableIntStateOf(0) }
    val places = remember(zones) { zones.map { it.toPlace() } }
    keys.page = { page = it }
    keys.search = { page = Page.TRIPS; searches++ }
    keys.sync = { work.launch { desk.sync() } }
    LaunchedEffect(prefs.repo) { while (prefs.repo.isNotEmpty()) { desk.sync(); delay(EVERY) } }
    CompositionLocalProvider(
        LocalContainer provides container, LocalUndo provides undo, LocalKeys provides keys, LocalPlaces provides places, LocalGarage provides settings.vehicles,
        LocalTiles provides tiles.takeIf { prefs.tiles },
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            BoxWithConstraints {
                val wide = maxWidth >= WIDE
                val kept = rememberSaveableStateHolder()
                val open: (Long) -> Unit = { n -> desk.library.idOf(n)?.let { trip = it; roads = null } }
                val pane: @Composable () -> Unit = {
                    BackHandler(page.tab != page) { page = page.tab }
                    // Each page is where it was left.
                    kept.SaveableStateProvider(page) {
                        when (page) {
                            Page.TRIPS -> TripsList(memory, desk, state, keys, searches, trip.takeIf { wide && roads == null }, onSync = { page = Page.BACKUP }) { trip = it; roads = null }
                            Page.INSIGHTS -> InsightsScreen(onTrip = open, onRoads = { k, b, w -> roads = Roads(k, b, w) })
                            Page.SETTINGS -> SettingsPage(desk, state) { page = it }
                            Page.DISPLAY -> DisplayPage(desk, prefs) { page = Page.SETTINGS }
                            Page.ABOUT -> AboutPage { page = Page.SETTINGS }
                            Page.PLACES -> ZonesScreen { page = Page.SETTINGS }
                            Page.BACKUP -> BackupPage(desk, state, prefs, work) { page = Page.SETTINGS }
                        }
                    }
                }
                // Beside a page there is always a trip: the newest, until another is chosen.
                LaunchedEffect(wide, trip == null, state.version) {
                    if (wide && trip == null) trip = withContext(Dispatchers.IO) { desk.library.trips(Filter(twins = false), 1).firstOrNull()?.id }
                }
                val beside: @Composable () -> Unit = {
                    val r = roads
                    val t = trip
                    if (r != null) key(r) { RoadsScreen(r.kind, r.back, r.who, onBack = { roads = null }, onTrip = open) }
                    else if (t != null) key(t) { TripView(desk, state, t, onBack = if (wide) null else ({ trip = null })) { trip = it } }
                    else if (state.busy != null) Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
                }
                if (wide) Row {
                    Rail(page) { page = it }
                    Box(Modifier.width(PANE).fillMaxHeight()) { pane() }
                    VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Box(Modifier.weight(1f).fillMaxHeight()) { beside() }
                } else {
                    Column { Box(Modifier.weight(1f)) { pane() }; Bar(page) { page = it } }
                    // Over the page, which stays as it was left.
                    if (roads != null || trip != null) Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        BackHandler { if (roads != null) roads = null else trip = null }
                        beside()
                    }
                }
                SnackbarHost(undo.snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = if (wide) 8.dp else 88.dp))
            }
        }
    }
}

private const val EVERY = 15 * 60_000L

private val TABS = listOf(
    Triple(Page.TRIPS, HejjeIcons.Trips, R.string.tab_trips), Triple(Page.INSIGHTS, HejjeIcons.Insights, R.string.tab_insights), Triple(Page.SETTINGS, HejjeIcons.Settings, R.string.tab_settings),
)

/** The phone's tabs, at its bottom. */
@Composable
private fun Bar(page: Page, go: (Page) -> Unit) = Box {
    val c = MaterialTheme.colorScheme
    NavigationBar(containerColor = c.background, tonalElevation = 0.dp) {
        for ((target, icon, label) in TABS) NavigationBarItem(
            selected = page.tab == target, onClick = { go(target) }, icon = { Icon(icon, null) }, label = { Text(stringResource(label)) },
            colors = NavigationBarItemDefaults.colors(c.onPrimaryContainer, c.onSurface, c.primaryContainer, c.onSurfaceVariant, c.onSurfaceVariant),
        )
    }
    HorizontalDivider(color = c.outlineVariant)
}

/** The same tabs at the side of a wide window. */
@Composable
private fun Rail(page: Page, go: (Page) -> Unit) = Row {
    val c = MaterialTheme.colorScheme
    NavigationRail(containerColor = c.background) {
        Spacer(Modifier.height(56.dp))
        for ((target, icon, label) in TABS) NavigationRailItem(
            selected = page.tab == target, onClick = { go(target) }, icon = { Icon(icon, null) }, label = { Text(stringResource(label)) },
            colors = NavigationRailItemDefaults.colors(c.onPrimaryContainer, c.onSurface, c.primaryContainer, c.onSurfaceVariant, c.onSurfaceVariant),
        )
    }
    VerticalDivider(color = c.outlineVariant)
}
