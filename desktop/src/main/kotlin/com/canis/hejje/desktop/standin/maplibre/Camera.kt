package org.maplibre.android.camera

import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap

data class CameraPosition(val target: LatLng?, val zoom: Double) {
    class Builder {
        private var target: LatLng? = null
        private var zoom = 0.0
        fun target(t: LatLng) = apply { target = t }
        fun zoom(z: Double) = apply { zoom = z }
        fun build() = CameraPosition(target, zoom)
    }
}

/** Where a map is to go, worked out when it goes. */
fun interface CameraUpdate { fun of(map: MapLibreMap): CameraPosition? }

object CameraUpdateFactory {
    fun newCameraPosition(p: CameraPosition) = CameraUpdate { p }
    fun newLatLngZoom(at: LatLng, zoom: Double) = CameraUpdate { CameraPosition(at, zoom) }
    fun newLatLngBounds(box: LatLngBounds, left: Int, top: Int, right: Int, bottom: Int) = CameraUpdate { it.getCameraForLatLngBounds(box, intArrayOf(left, top, right, bottom)) }
}
