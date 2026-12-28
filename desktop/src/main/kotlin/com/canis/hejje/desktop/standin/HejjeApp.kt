package com.canis.hejje

import android.content.Context

/** Reached through a [Context] on the phone; here every page gets the container directly. */
class HejjeApp(val container: AppContainer) : Context()
