package androidx.compose.ui.viewinterop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import org.maplibre.android.maps.MapView
import android.content.Context

/** Maps are the only views from before Compose. */
@Composable fun AndroidView(factory: (Context) -> MapView, modifier: Modifier = Modifier) = remember { factory(Context.it) }.Content(modifier)
