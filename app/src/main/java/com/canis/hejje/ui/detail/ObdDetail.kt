package com.canis.hejje.ui.detail

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.canis.hejje.R
import com.canis.hejje.domain.Formatter
import com.canis.hejje.obd.ObdStats
import com.canis.hejje.ui.ObdFormat
import com.canis.hejje.ui.components.BandBars
import com.canis.hejje.ui.components.InfoTitle
import com.canis.hejje.ui.components.SectionTitle
import com.canis.hejje.ui.components.SeriesChart
import com.canis.hejje.ui.components.StatRow
import com.canis.hejje.ui.components.StatTile
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/** The trip's car figures from the OBD adapter: engine, time by RPM, and the car's health. */
@Composable
internal fun ObdSections(s: ObdStats, f: Formatter, intake: @Composable () -> Unit = {}) {
    val est = stringResource(R.string.obd_est)
    Column {
        SectionTitle(stringResource(R.string.obd_engine_section))
        // Only what the car reported on this trip: no tiles of dashes for readings it never gives.
        val tiles = buildList {
            if (s.fuel != null) {
                add(stringResource(R.string.obd_fuel_used) + " · " + est to ObdFormat.fuel(s.fuel, s.fuelUnit))
                add(stringResource(R.string.obd_economy) + " · " + est to (s.economy?.let { ObdFormat.economy(it, s.fuelUnit, f.miles) } ?: "–"))
            }
            s.idleMs?.let { add(stringResource(R.string.obd_idling) to f.duration(it)) }
            s.idleFuel?.takeIf { s.idleMs != null }?.let { add(stringResource(R.string.obd_idle_fuel) to ObdFormat.fuel(it, s.fuelUnit)) }
            if (s.rpmMax != null) {
                add(stringResource(R.string.obd_rpm_avg_top) to (if (s.rpmAvg == null) "–" else "%,d / %,d".format(s.rpmAvg.roundToInt(), s.rpmMax.roundToInt())))
            }
            if (s.coolantMax != null) {
                add(stringResource(R.string.obd_warm_up) to (s.warmUpMs?.let { f.duration(it) } ?: "–"))
                add(stringResource(R.string.obd_coolant_peak) to ObdFormat.temp(s.coolantMax))
            }
            if (s.voltStart != null && s.voltEnd != null) add(stringResource(R.string.obd_battery) to "%.1f → %.1f V".format(s.voltStart, s.voltEnd))
        }
        tiles.chunked(2).forEach { row ->
            StatRow {
                row.forEach { (label, value) -> StatTile(label, value, Modifier.weight(1f)) }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        s.rpmBandsMs?.takeIf { it.sum() > 0 }?.let { bands ->
            SectionTitle(stringResource(R.string.insights_rpm_bands))
            BandBars(bands.toList(), f, label = { ObdFormat.rpmBand(it, s.rpmEdges) })
        }
        // Trips stored before readings were checked: say what was left out.
        if (s.rpmLeftOut > 0) {
            Text(
                stringResource(R.string.obd_rpm_left_out, "%,d".format(s.rpmLimit.roundToInt())),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        intake()
        SectionTitle(stringResource(R.string.obd_health_section))
        StatRow {
            StatTile(stringResource(R.string.obd_fault_lamp), stringResource(if (s.mil) R.string.obd_lamp_on else R.string.obd_lamp_off), Modifier.weight(1f))
            StatTile(
                stringResource(R.string.obd_codes),
                if (s.codes.isEmpty()) stringResource(R.string.obd_codes_none) else s.codes.joinToString(", "),
                Modifier.weight(1f),
            )
        }
        val obdPct = (s.share * 100).roundToInt()
        Text(
            stringResource(R.string.obd_source_share, obdPct, 100 - obdPct),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 10.dp),
        )
    }
}

/** The air going into the engine over the drive ([values], see [com.canis.hejje.obd.IntakeTrend]), in line with the other charts. */
@Composable
internal fun IntakeSection(values: FloatArray, selected: Int, onSelect: (Int) -> Unit) {
    val known = values.filter { !it.isNaN() }
    if (known.size < 2) return
    val lo = known.min()
    val hi = known.max()
    // At least 20 degrees tall, so a steady temperature looks steady.
    val low = floor(((lo + hi) / 2f - max(20f, hi - lo) / 2f) / 5f) * 5f
    val high = ceil(((lo + hi) / 2f + max(20f, hi - lo) / 2f) / 5f) * 5f
    InfoTitle(stringResource(R.string.obd_intake), stringResource(R.string.obd_intake_note))
    SeriesChart(
        values, low, high, ObdFormat.temp(high), ObdFormat.temp(low),
        stringResource(R.string.obd_intake_description, ObdFormat.temp(lo), ObdFormat.temp(hi)),
        selected = selected, onSelect = onSelect, valueLabel = { ObdFormat.temp(it) },
    )
    StatRow {
        StatTile(stringResource(R.string.obd_intake_low), ObdFormat.temp(lo), Modifier.weight(1f))
        StatTile(stringResource(R.string.obd_intake_high), ObdFormat.temp(hi), Modifier.weight(1f))
    }
}
