package org.maplibre.android.maps

import android.content.res.Resources
import android.graphics.Bitmap
import kotlinx.serialization.json.Json
import org.maplibre.android.MapLibre
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.sources.OtherSource
import org.maplibre.android.style.sources.Source
import org.maplibre.nativeffi.Completion
import org.maplibre.nativeffi.ImageSourceOptions
import org.maplibre.nativeffi.JsonDocument
import org.maplibre.nativeffi.MapHandle
import org.maplibre.nativeffi.PremultipliedRgba8Image
import org.maplibre.nativeffi.StyleImageOptions
import kotlinx.coroutines.ExperimentalCoroutinesApi

/** What a map shows. The engine is told in the order things are said; what is on it is known here at once. */
class Style internal constructor(private val map: MapHandle, json: String) {
    class Builder { internal var json = ""; /** What comes with the app is asked of [org.maplibre.android.MapLibre]; the engine would look for "asset://" among files. */ fun fromJson(j: String) = apply { json = j.replace("asset://", MapLibre.OWN) } }

    private val all = ArrayList<Layer>()
    private val sources = HashMap<String, Source>()
    private val images = HashMap<String, Bitmap>()
    /** Another style took its place, or the map is gone. */
    @Volatile internal var over = false
    internal val credit: String

    init {
        val o = Json.parseToJsonElement(json).jsonObject
        o["layers"]!!.jsonArray.forEach { l -> all += Layer.of(l.jsonObject).also { it.style = this } }
        o["sources"]!!.jsonObject.keys.forEach { sources[it] = OtherSource(it).also { s -> s.style = this } }
        credit = o["sources"]!!.jsonObject.values.mapNotNull { it.jsonObject["attribution"]?.jsonPrimitive?.content }.distinct().joinToString("  ·  ")
    }

    private fun check() = check(!over) { "This style is no longer shown" }
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun Completion<*>.told(what: String) { if (LOG) asDeferred().let { d -> d.invokeOnCompletion { e -> if (e != null) System.err.println("map: $what: $e") } } }

    val layers: List<Layer> get() = all
    fun getLayer(id: String): Layer? = all.firstOrNull { it.id == id }
    @Suppress("UNCHECKED_CAST") fun <T : Layer> getLayerAs(id: String): T? = getLayer(id) as T?
    fun addLayer(l: Layer) = put(l, all.size)
    fun addLayerBelow(l: Layer, below: String) = put(l, at(below))
    fun addLayerAbove(l: Layer, above: String) = put(l, at(above) + 1)
    private fun at(id: String) = all.indexOfFirst { it.id == id }.also { require(it >= 0) { "No layer $id" } }
    private fun put(l: Layer, i: Int) {
        check()
        require(getLayer(l.id) == null) { "Layer ${l.id} is there already" }
        map.addStyleLayerJson(l.json().toString(), all.getOrNull(i)?.id).told("layer ${l.id}")
        all.add(i, l)
        l.style = this
    }
    fun removeLayer(id: String): Boolean {
        check()
        val l = getLayer(id) ?: return false
        map.removeStyleLayer(id).told("without layer $id")
        l.style = null
        return all.remove(l)
    }
    internal fun property(id: String, name: String, value: JsonElement) { check(); map.setStyleLayerProperty(id, name, value.toString()).told("$id $name") }

    fun getSource(id: String): Source? = sources[id]
    @Suppress("UNCHECKED_CAST") fun <T : Source> getSourceAs(id: String): T? = sources[id] as T?
    fun addSource(s: Source) { check(); require(s.id !in sources) { "Source ${s.id} is there already" }; sources[s.id] = s; s.add(this) }
    fun removeSource(id: String) { check(); if (sources.remove(id) != null) map.removeStyleSource(id).told("without source $id") }
    internal fun source(id: String, o: JsonObject) = map.addStyleSourceJson(id, o.toString()).told("source $id")
    internal fun data(id: String, json: String) { check(); map.setGeoJsonSourceData(id, JsonDocument.Text(json)).told("data $id") }
    internal fun picture(id: String, b: Bitmap) { check(); map.updateImageSource(id, ImageSourceOptions(image = b.engine())).told("picture $id") }

    fun getImage(name: String): Bitmap? = images[name]
    fun addImage(name: String, b: Bitmap) {
        check()
        images[name] = b
        map.setStyleImage(name, b.engine(), StyleImageOptions(pixelRatio = Resources.displayMetrics.density)).told("image $name")
    }
    private fun Bitmap.engine() = PremultipliedRgba8Image(width.toUInt(), height.toUInt(), (width * 4).toUInt(), rgba())

    private companion object { val LOG = System.getProperty("hejje.map") == "log" }
}
