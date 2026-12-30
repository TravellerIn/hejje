package com.canis.hejje.ui.trips

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.canis.hejje.data.SettingsData
import com.canis.hejje.domain.Formatter
import com.canis.hejje.recording.LiveState
import com.canis.hejje.ui.theme.LocalReduceMotion

/** Top of the Trips tab: where the vehicle is parked, or the drive being recorded, each on its map. */
@Composable
fun InstrumentCluster(
    settings: SettingsData,
    live: LiveState?,
    f: Formatter,
    onParked: () -> Unit,
    modifier: Modifier = Modifier,
    parkedPlace: String? = null,
    obd: com.canis.hejje.obd.ObdLive? = null,
    onVehicle: () -> Unit = {},
    onSetUp: () -> Unit = {},
    onMap: () -> Unit = {},
) {
    // Kept while the drive card fades out after the drive ends.
    var lastLive by remember { mutableStateOf(live) }
    if (live != null) lastLive = live
    Box(
        modifier.fillMaxWidth().clip(RoundedCornerShape(bottomStart = 36.dp, bottomEnd = 36.dp)).background(MaterialTheme.colorScheme.primaryContainer)
            .animateContentSize(tween(if (LocalReduceMotion.current) 0 else 450, easing = FastOutSlowInEasing)),
    ) {
        Crossfade(live != null, label = "cluster") { recording ->
            val shown = lastLive
            if (recording && shown != null) DriveCard(shown, f, obd, settings.vehicle(shown.vehicleId), onVehicle, onMap)
            else IdleCard(settings, parkedPlace, f, onParked, onSetUp)
        }
    }
}
