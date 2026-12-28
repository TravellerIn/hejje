package com.canis.hejje.ui.stretch

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.canis.hejje.desktop.RoadsMap
import com.canis.hejje.ui.map.MapCentre
import com.canis.hejje.ui.map.MapFrame
import com.canis.hejje.ui.map.MapRoute

/** The roads page's map. */
@Composable
internal fun StretchMap(
    lines: List<MapRoute>, often: List<Int>?, frame: List<MapRoute>, a: Pair<Double, Double>?, b: Pair<Double, Double>?, stretch: MapRoute?, centre: MapCentre,
    onTap: (lat: Double, lon: Double, reachM: Double) -> Unit, modifier: Modifier, description: String, size: MapFrame?, highlight: Pair<Double, Double>?,
) = RoadsMap(lines, often, modifier, description, size, highlight, centre, onTap)
