package com.canis.hejje.desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.canis.hejje.ui.theme.HejjeTheme
import android.content.Context
import org.maplibre.android.MapLibre
import org.maplibre.android.RenderingEngine
import org.maplibre.android.WellKnownTileServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.io.RandomAccessFile

fun main() {
    val dir = Desk.folder().apply { mkdirs() }
    // Two windows on one library would each think the other is another device.
    val only = RandomAccessFile(File(dir, "lock"), "rw").channel.tryLock()
    if (only == null) { System.err.println("Hejje is already open."); return }
    open(Desk(dir))
}

fun open(desk: Desk) {
    val work = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    // Starting the map engine takes a moment: not on the window's thread. Without one, maps are drawn plainly.
    work.launch(Dispatchers.IO) { runCatching { MapLibre.online = desk.prefs.value.tiles; MapLibre.getInstance(Context.it, null, WellKnownTileServer.MapLibre, RenderingEngine.Type.VULKAN) } }
    application {
        val prefs by desk.prefs.collectAsState()
        val window = rememberWindowState(size = DpSize(prefs.width.dp, prefs.height.dp))
        val keys = remember { Keys() }
        Window(
            onCloseRequest = { desk.set { it.copy(width = window.size.width.value.toInt(), height = window.size.height.value.toInt()) }; exitApplication() },
            state = window, title = "Hejje", onPreviewKeyEvent = keys::on, onKeyEvent = keys::after,
        ) {
            LaunchedEffect(Unit) { this@Window.window.minimumSize = java.awt.Dimension(400, 600) }
            HejjeTheme(prefs.theme) { App(desk, work, keys) }
        }
    }
}
