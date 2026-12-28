package com.canis.hejje.ui.detail

import com.canis.hejje.data.SimilarDrives
import com.canis.hejje.domain.Usual

/** What "Compared to usual" shows; nothing when both are empty. */
class UsualState(val drive: Usual? = null, val segments: List<SimilarDrives.OnTheWay> = emptyList())
