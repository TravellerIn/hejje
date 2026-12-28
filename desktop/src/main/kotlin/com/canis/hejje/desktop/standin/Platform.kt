package androidx.compose.ui.platform

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.view.View
import androidx.compose.runtime.staticCompositionLocalOf

val LocalContext = staticCompositionLocalOf { Context.it }
val LocalConfiguration = staticCompositionLocalOf { Configuration() }
val LocalResources = staticCompositionLocalOf { Resources }
val LocalView = staticCompositionLocalOf { View() }
