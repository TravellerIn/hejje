package com.canis.hejje.desktop

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.canis.hejje.R
import com.canis.hejje.ui.components.HejjeIcons
import com.canis.hejje.ui.components.ScreenPadding
import com.canis.hejje.ui.components.SheetParts
import com.canis.hejje.ui.insights.Sections
import com.canis.hejje.ui.map.MapButton
import com.canis.hejje.ui.map.MapEdge
import com.canis.hejje.ui.map.MapSizeButton
import com.canis.hejje.ui.map.OverlayButton
import com.canis.hejje.ui.map.RecentreButton
import com.canis.hejje.ui.map.mapFrame
import com.canis.hejje.ui.theme.LocalPalette

/** The map alone in the window: the lists and figures beside it are put away. */
class FullMap { var on by mutableStateOf(false) }
val LocalFullMap = staticCompositionLocalOf { FullMap() }

/** The panel of figures beside a map. */
private val PANEL = 400.dp
/** From here a page has room for its map, its graphs under it and its figures at the side. */
private val ROOMY = 1000.dp
/** Below, as next to the chat, there is one column, under the map. */
private val SLIM = 760.dp
/** From here the graphs stand in two columns. */
private val TWO = 880.dp

/** Of a page's items only those that [keep] wants, so that one page can fill several columns. */
private class Part(private val to: LazyListScope, private val keep: (Any?) -> Boolean) : LazyListScope by to {
    override fun item(key: Any?, contentType: Any?, content: @Composable LazyItemScope.() -> Unit) { if (keep(key)) to.item(key, contentType, content) }
}

@Composable
private fun Items(modifier: Modifier, list: LazyListState, content: LazyListScope.() -> Unit) = Box(modifier) {
    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(start = ScreenPadding, end = ScreenPadding, bottom = 32.dp), content = content)
    VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
}

/**
 * A page of the phone that is a sheet over a map, laid out for a desktop: the map stays in full view, the figures are
 * in a panel at its side and, for a trip, the graphs (the items from [graphs] on) under it. With less room the graphs
 * and the figures share the space under the map. The order of the page stays the phone's, column by column.
 */
@Composable
fun BesideMap(p: SheetParts, graphs: List<String> = emptyList()) {
    val full = LocalFullMap.current
    val line = MaterialTheme.colorScheme.outlineVariant
    BackHandler(full.on) { full.on = false }
    DisposableEffect(Unit) { onDispose { full.on = false } }
    // How much of the height is the map's; the line below it is dragged.
    var share by rememberSaveable { mutableFloatStateOf(0.54f) }
    val first = rememberLazyListState()
    val second = rememberLazyListState()
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val under = graphs.isNotEmpty() || maxWidth < SLIM
        val side = maxWidth >= if (graphs.isEmpty()) SLIM else ROOMY
        val tall = constraints.maxHeight.toFloat()
        // Too narrow for two columns under the map: one, with all of the page.
        val one = !side && maxWidth < SLIM
        val panel: @Composable (Modifier) -> Unit = { m ->
            Items(m, p.list) {
                item(key = "head") { Column(Modifier.fillMaxWidth().padding(top = 16.dp)) { p.head(this) } }
                Part(this) { one || it !in graphs }.apply(p.content)
            }
        }
        val room = if (side) maxWidth - PANEL else maxWidth
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Box(Modifier.weight(if (under && !full.on) share else 1f).fillMaxWidth().clipToBounds().background(LocalPalette.current.mapBackground)) { Map(p, full) }
                if (under && !full.on) {
                    Box(
                        Modifier.fillMaxWidth().height(16.dp).pointerHoverIcon(PointerIcon(java.awt.Cursor(java.awt.Cursor.N_RESIZE_CURSOR)))
                            .draggable(rememberDraggableState { share = (share + it / tall).coerceIn(0.25f, 0.8f) }, Orientation.Vertical)
                            .semantics { contentDescription = "Drag to make the map larger or smaller" },
                        Alignment.Center,
                    ) { Box(Modifier.size(32.dp, 4.dp).clip(CircleShape).background(line)) }
                    Row(Modifier.weight(1f - share).fillMaxWidth()) {
                        if (!side) { panel(Modifier.weight(1f).fillMaxHeight()); if (!one) VerticalDivider(color = line) }
                        if (one) Unit
                        else if (side && room >= TWO) {
                            Items(Modifier.weight(1f).fillMaxHeight(), first) { Part(this) { it in graphs.take(2) }.apply(p.content) }
                            Items(Modifier.weight(1f).fillMaxHeight(), second) { Part(this) { it in graphs.drop(2) }.apply(p.content) }
                        } else Items(Modifier.weight(1f).fillMaxHeight(), first) { Part(this) { it in graphs }.apply(p.content) }
                    }
                }
            }
            if (side && !full.on) { VerticalDivider(color = line); panel(Modifier.width(PANEL.coerceAtMost(this@BoxWithConstraints.maxWidth / 2)).fillMaxHeight()) }
        }
    }
}

/** The map with its buttons where the phone has them. */
@Composable
private fun BoxScope.Map(p: SheetParts, full: FullMap) {
    p.map(this, mapFrame(full = false, topButtons = true))
    RecentreButton(p.centre, Modifier.align(Alignment.BottomEnd).padding(end = ScreenPadding, bottom = MapEdge + MapButton + 8.dp))
    MapSizeButton(full.on, Modifier.align(Alignment.BottomEnd).padding(end = ScreenPadding, bottom = MapEdge)) { full.on = !full.on }
    Row(Modifier.fillMaxWidth().padding(horizontal = ScreenPadding, vertical = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        p.onBack?.let { back -> OverlayButton(HejjeIcons.Back, stringResource(R.string.action_back)) { if (full.on) full.on = false else back() } }
        Box(Modifier.weight(1f), Alignment.Center) { Box(Modifier.width(420.dp), Alignment.Center) { p.middle() } }
        Box(Modifier.sizeIn(minWidth = MapButton, minHeight = MapButton)) { p.end() }
    }
}

/** Insights across the window: the time and the vehicle on top, the sections in two or three columns, read downwards. */
@Composable
fun BesideEachOther(s: Sections) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val scroll = rememberScrollState()
    val top = listOf("period", "who", "roads-note")
    val columns: List<List<String>> = if (maxWidth >= 1240.dp) listOf(listOf("overview", "highlights"), listOf("when", "how"), listOf("where", "segments", "engine"))
    else listOf(listOf("overview", "highlights", "when"), listOf("how", "where", "segments", "engine"))
    val each: Dp = 640.dp
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(bottom = 32.dp)) {
        Column(Modifier.width(each.coerceAtMost(this@BoxWithConstraints.maxWidth))) { s.all.filter { it.first in top }.forEach { it.second() } }
        Row(Modifier.fillMaxWidth()) {
            for ((i, keys) in columns.withIndex()) Column(Modifier.weight(1f)) {
                // What is in no list comes last, rather than not at all.
                s.all.filter { (k, _) -> k in keys || i == columns.lastIndex && k !in top && columns.none { k in it } }.forEach { it.second() }
            }
        }
    }
    VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
}
