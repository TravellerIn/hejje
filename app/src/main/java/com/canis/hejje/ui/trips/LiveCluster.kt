package com.canis.hejje.ui.trips

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.canis.hejje.R
import com.canis.hejje.domain.Formatter
import com.canis.hejje.domain.MotionState
import com.canis.hejje.obd.ObdLive
import com.canis.hejje.obd.ObdStatus
import com.canis.hejje.recording.LiveState
import java.util.Locale

// Live-drive helpers shared by the drive card and the live page.

private const val STALE_MS = 3_000L
/** A speed this uncertain (one standard deviation, m/s) is shown as an estimate. */
private const val UNSURE_SIGMA = 1.0f

/** Whether the live speed is an estimate: no clear state, GPS quiet, or a wide error. */
internal fun liveUncertain(live: LiveState, now: Long): Boolean =
    live.gap || live.motion == MotionState.UNKNOWN || now - live.lastFixAt > STALE_MS ||
        (!live.speedSigma.isNaN() && live.speedSigma > UNSURE_SIGMA)

/** The speed to show: the car's own ([car]) while the adapter answers, else GPS; null shows a dash, [unsure] greys it. */
internal class ShownSpeed(val speed: Float?, val car: Boolean, val unsure: Boolean) {
    @Composable
    fun said(f: Formatter): String = when {
        speed == null -> stringResource(R.string.drive_speed_unknown)
        unsure -> stringResource(R.string.drive_speed_unsure, f.speed(speed))
        else -> stringResource(R.string.drive_speed, f.speed(speed))
    }

    companion object {
        fun of(live: LiveState, obd: ObdLive?, now: Long): ShownSpeed {
            val car = obd?.takeIf { it.status == ObdStatus.LIVE }?.sample?.speed?.takeUnless { it.isNaN() }?.div(3.6f)
            return ShownSpeed(car ?: live.speed.takeIf { live.hasFix && !live.gap }, car != null, car == null && liveUncertain(live, now))
        }
    }
}

/** Elapsed time as on a stopwatch: 18:42, or 1:05:12 from an hour. */
internal fun elapsed(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600
    return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, s % 3600 / 60, s % 60)
    else String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60)
}
