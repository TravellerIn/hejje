package com.canis.hejje.ui.detail

import android.content.res.Resources
import com.canis.hejje.R
import com.canis.hejje.domain.Formatter
import com.canis.hejje.domain.StartGap

/** The same words as on the phone's trip page, whose file is not shared. */
internal fun startGapText(gap: StartGap, metres: Double?, f: Formatter): String =
    if (metres == null) Resources.getString(R.string.detail_gap_unknown)
    else Resources.getString(if (gap.from == StartGap.HOME) R.string.detail_gap_home else R.string.detail_gap_parked, f.distance(metres))
