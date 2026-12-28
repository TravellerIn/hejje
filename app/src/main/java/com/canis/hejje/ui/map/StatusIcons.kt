package com.canis.hejje.ui.map

import androidx.compose.runtime.Composable

/** Light status bar icons over a dark map and dark ones over a bright map; [dark] null leaves them as the theme has them. */
@Composable
internal fun StatusIcons(dark: Boolean?) {
    val window = androidx.activity.compose.LocalActivity.current?.window ?: return
    if (dark == null) return
    androidx.compose.runtime.DisposableEffect(window) {
        val bars = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
        val before = bars.isAppearanceLightStatusBars
        onDispose { bars.isAppearanceLightStatusBars = before }
    }
    androidx.compose.runtime.SideEffect { androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = !dark }
}
