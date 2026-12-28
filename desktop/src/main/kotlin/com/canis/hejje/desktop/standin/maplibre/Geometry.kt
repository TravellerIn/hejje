package org.maplibre.android.geometry

data class LatLng(val latitude: Double, val longitude: Double)
class LatLngQuad(val topLeft: LatLng, val topRight: LatLng, val bottomRight: LatLng, val bottomLeft: LatLng)

data class LatLngBounds(val latitudeNorth: Double, val longitudeEast: Double, val latitudeSouth: Double, val longitudeWest: Double) {
    val latitudeSpan get() = latitudeNorth - latitudeSouth
    val longitudeSpan get() = longitudeEast - longitudeWest

    class Builder {
        private val all = ArrayList<LatLng>()
        fun includes(points: List<LatLng>) = apply { all += points }
        fun build() = LatLngBounds(all.maxOf { it.latitude }, all.maxOf { it.longitude }, all.minOf { it.latitude }, all.minOf { it.longitude })
    }
    companion object { fun from(north: Double, east: Double, south: Double, west: Double) = LatLngBounds(north, east, south, west) }
}
