package com.canis.hejje.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.canis.hejje.R
import com.canis.hejje.data.ExtraForm
import com.canis.hejje.data.held
import com.canis.hejje.domain.Extras
import com.canis.hejje.domain.Formatter
import com.canis.hejje.domain.Saved
import com.canis.hejje.ui.components.InfoTitle
import com.canis.hejje.ui.components.ShareBars
import kotlin.math.roundToInt

/** The kinds of road (metres of each, [Extras.UNKNOWN] included) and the landscapes of a drive; empty while they are not known. */
class GroundState(val roads: Map<String, Double> = emptyMap(), val lands: List<Extras.Crossed> = emptyList()) {
    companion object {
        /** [distanceM]: the whole drive. Where the roads of only a part of it are known (a drive that was added to), the rest is said to be unknown. */
        fun of(known: Map<String, Saved>, start: Long, end: Long, distanceM: Double) = GroundState(
            known[Extras.ROAD]?.takeIf { it.state == Extras.DONE }?.let { s ->
                val m = runCatching { Extras.sums(Extras.clip(ExtraForm.spans(s.body), start, end)) }.getOrNull() ?: return@let null
                if (s.fits(start, end)) m else m + (Extras.UNKNOWN to (m[Extras.UNKNOWN] ?: 0.0) + (distanceM - m.values.sum()).coerceAtLeast(0.0))
            }?.takeIf { m -> Extras.ROADS.any { (m[it] ?: 0.0) > 0 } }.orEmpty(),
            known.held(Extras.LAND, start, end, ExtraForm::spans)?.let { Extras.crossed(Extras.clip(it, start, end)) }.orEmpty(),
        )
    }
}

/** How much of the drive was in the city, on highways, main and small roads. What is not known is said, not shared out. */
@Composable
internal fun RoadSection(roads: Map<String, Double>, f: Formatter) {
    InfoTitle(stringResource(R.string.road_title), stringResource(R.string.road_note))
    RoadBars(roads, f)
    val unknown = roads[Extras.UNKNOWN] ?: 0.0
    if (unknown >= 100) Text(stringResource(R.string.road_unknown, f.distance(unknown)), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun RoadBars(roads: Map<String, Double>, f: Formatter) {
    val total = Extras.ROADS.sumOf { roads[it] ?: 0.0 }
    val shown = Extras.ROADS.filter { (roads[it] ?: 0.0) >= 50 }
    if (total <= 0) return
    ShareBars(
        shown.map { (roads.getValue(it) / total).toFloat() },
        value = { i ->
            val m = roads.getValue(shown[i])
            val percent = (m / total * 100).roundToInt()
            f.distance(m) + " · " + if (percent == 0) stringResource(R.string.percent_under, 1) else stringResource(R.string.percent, percent)
        },
        label = { i ->
            stringResource(
                when (shown[i]) {
                    Extras.CITY -> R.string.road_city
                    Extras.HIGHWAY -> R.string.road_highway
                    Extras.MAIN -> R.string.road_main
                    else -> R.string.road_small
                },
            )
        },
        valueWidth = 128.dp,
    )
}

/** The landscapes in the order they were crossed, each with where in the drive. */
@Composable
internal fun LandSection(lands: List<Extras.Crossed>, f: Formatter) {
    InfoTitle(stringResource(R.string.land_title), stringResource(R.string.land_note))
    lands.forEach { l ->
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(l.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.land_range, f.whole(l.fromM), f.whole(l.toM), f.distanceUnit), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
