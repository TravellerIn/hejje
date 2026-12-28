package com.canis.hejje.ui.trips

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import com.canis.hejje.ui.theme.LocalPalette

/** Colours of the cluster: a dark dashboard in the dark theme, a light one in the light theme. */
internal class DashColors(
    val panelTop: Color,
    val panelBottom: Color,
    val edge: Color,
    val highlight: Color,
    val text: Color,
    val muted: Color,
    val accent: Color,
    val window: Color,
    val drumLight: Color,
    val drumDark: Color,
    /** Shadow inside the top edge of recessed parts (chips, odometer window). */
    val recess: Color,
    val glare: Color,
    val lip: Color,
    /** Drum shading towards its top and bottom edges, and the shine across its middle. */
    val drumShade: Color,
    val drumShine: Color,
    val wordShadow: Shadow?,
    val panelAmbient: Color,
    val panelSpot: Color,
    /** Face of the compass, and the unlit part of the speedometer's scale. */
    val dial: Color,
    val track: Color,
)

internal val DarkDash = DashColors(
    panelTop = Color(0xFF24282C), panelBottom = Color(0xFF15181A),
    edge = Color.White.copy(alpha = 0.06f), highlight = Color.White.copy(alpha = 0.08f),
    text = Color(0xFFECE9E6), muted = Color(0xFF8E8984), accent = Color(0xFFFF7A33),
    window = Color(0xFF0B0C0D), drumLight = Color(0xFF3A3F45), drumDark = Color(0xFF1A1D20),
    recess = Color.Black.copy(alpha = 0.55f), glare = Color.White.copy(alpha = 0.13f), lip = Color.White.copy(alpha = 0.06f),
    drumShade = Color.Black.copy(alpha = 0.65f), drumShine = Color.White.copy(alpha = 0.07f),
    wordShadow = Shadow(Color.Black.copy(alpha = 0.6f), Offset(0f, 3f), 6f),
    panelAmbient = Color.Black.copy(alpha = 0.2f), panelSpot = Color.Black.copy(alpha = 0.35f),
    dial = Color(0xFF1B1E21), track = Color(0xFF2C3034),
)

internal val LightDash = DashColors(
    panelTop = Color(0xFFFFFFFF), panelBottom = Color(0xFFF3F0EC),
    edge = Color.Black.copy(alpha = 0.07f), highlight = Color.White,
    text = Color(0xFF1E1C1A), muted = Color(0xFF77706A), accent = Color(0xFFE8590C),
    window = Color(0xFFE9E5E0), drumLight = Color(0xFFFFFFFF), drumDark = Color(0xFFE0DBD5),
    recess = Color.Black.copy(alpha = 0.10f), glare = Color.White.copy(alpha = 0.45f), lip = Color.White,
    drumShade = Color.Black.copy(alpha = 0.16f), drumShine = Color.White.copy(alpha = 0.5f),
    wordShadow = null,
    panelAmbient = Color.Black.copy(alpha = 0.10f), panelSpot = Color.Black.copy(alpha = 0.18f),
    dial = Color(0xFFEEEAE5), track = Color(0xFFDDD7D0),
)

internal val Dash: DashColors
    @Composable @ReadOnlyComposable get() = if (LocalPalette.current.isDark) DarkDash else LightDash
