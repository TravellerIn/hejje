package androidx.activity.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import com.canis.hejje.desktop.LocalKeys

/** Escape is the desktop's back button: what was opened last goes first. */
@Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    val keys = LocalKeys.current
    val back by rememberUpdatedState(onBack)
    DisposableEffect(enabled) {
        val mine = { back() }
        if (enabled) keys.back += mine
        onDispose { keys.back -= mine }
    }
}
