package com.canis.hejje.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModel
import com.canis.hejje.AppContainer
import com.canis.hejje.domain.NamedPlace
import com.canis.hejje.domain.Formatter
import com.canis.hejje.ui.components.LocalContainer

val LocalPlaces = staticCompositionLocalOf<List<NamedPlace>> { emptyList() }

/** Where the keyboard rests when no field has it. */
val LocalFocusRest = staticCompositionLocalOf<androidx.compose.ui.focus.FocusRequester?> { null }

/** What pages remember stays until the window closes, so going back to one is instant. */
val LocalModels = staticCompositionLocalOf { HashMap<String, ViewModel>() }

@Composable
inline fun <reified T : ViewModel> hejjeViewModel(key: String? = null, noinline make: (AppContainer) -> T): T {
    val container = LocalContainer.current
    return LocalModels.current.getOrPut(key ?: T::class.java.name) { make(container) } as T
}
