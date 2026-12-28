package org.maplibre.android.style.sources

import android.graphics.Bitmap
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.maplibre.android.geometry.LatLngQuad
import org.maplibre.android.maps.Style

abstract class Source(val id: String) {
    internal var style: Style? = null
    internal open fun add(to: Style) { style = to }
}

/** One the style itself has. */
internal class OtherSource(id: String) : Source(id)

class GeoJsonOptions {
    internal var metrics = false
    internal var tolerance = 0.375f
    fun withLineMetrics(on: Boolean) = apply { metrics = on }
    fun withTolerance(t: Float) = apply { tolerance = t }
}

class GeoJsonSource(id: String, private var data: String, private val options: GeoJsonOptions = GeoJsonOptions()) : Source(id) {
    override fun add(to: Style) {
        // Empty at first: what it holds is handed over as it is, not read and written once more.
        to.source(id, buildJsonObject {
            put("type", "geojson"); put("lineMetrics", options.metrics); put("tolerance", options.tolerance)
            putJsonObject("data") { put("type", "FeatureCollection"); putJsonArray("features") {} }
        })
        super.add(to)
        to.data(id, data)
    }
    fun setGeoJson(json: String) { data = json; style?.data(id, json) }
}

class ImageSource(id: String, private val at: LatLngQuad, private var bitmap: Bitmap) : Source(id) {
    override fun add(to: Style) {
        to.source(id, buildJsonObject {
            put("type", "image"); put("url", org.maplibre.android.MapLibre.NOTHING)
            putJsonArray("coordinates") { for (p in listOf(at.topLeft, at.topRight, at.bottomRight, at.bottomLeft)) addJsonArray { add(p.longitude); add(p.latitude) } }
        })
        super.add(to)
        to.picture(id, bitmap)
    }
    fun setImage(b: Bitmap) { bitmap = b; style?.picture(id, b) }

}
