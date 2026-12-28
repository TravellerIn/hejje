package androidx.compose.ui.res

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.painter.Painter

@Composable fun stringResource(id: Int): String = Resources.getString(id)
@Composable fun stringResource(id: Int, vararg args: Any): String = Resources.getString(id, *args)
@Composable fun pluralStringResource(id: Int, count: Int): String = Resources.getQuantityString(id, count)
@Composable fun pluralStringResource(id: Int, count: Int, vararg args: Any): String = Resources.getQuantityString(id, count, *args)

/** The Android app's own pictures. */
@Suppress("DEPRECATION")
@Composable
fun painterResource(id: Int): Painter = painterResource(Resources.name(id).let { n -> if (Resources::class.java.getResource("/drawable/$n.xml") != null) "drawable/$n.xml" else "drawable-nodpi/$n.png" })
