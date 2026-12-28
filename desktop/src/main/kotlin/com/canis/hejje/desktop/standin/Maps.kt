package com.canis.hejje.ui.map

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** The place editor's map. */
@Composable
fun TripMap(routes: List<MapRoute>, modifier: Modifier, center: Pair<Double, Double>, circles: List<MapCircle>, onCenterChanged: (Double, Double) -> Unit, description: String) =
    com.canis.hejje.desktop.TripMap(routes, modifier, center = center, circles = circles, onCenterChanged = onCenterChanged, description = description)
