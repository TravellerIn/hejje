package org.maplibre.android.offline

import android.content.Context
import org.maplibre.android.MapLibre

class OfflineManager private constructor() {
    fun setMaximumAmbientCacheSize(bytes: Long, done: Nothing?) { MapLibre.runtime.setMaximumAmbientCacheSize(bytes.toULong()) }
    fun clearAmbientCache(done: Nothing?) { MapLibre.runtime.runCacheDatabaseOperation(org.maplibre.nativeffi.CacheDatabaseOperation.CLEAR) }

    companion object { private val it = OfflineManager(); fun getInstance(context: Context) = it }
}
