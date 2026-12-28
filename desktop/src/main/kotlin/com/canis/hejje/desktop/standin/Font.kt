package androidx.compose.ui.text.font

import android.content.res.Resources

/** A font of the Android app, by its number there. */
fun Font(id: Int, weight: FontWeight): Font = androidx.compose.ui.text.platform.Font("font/${Resources.name(id)}.ttf", weight)
