package com.example.myapplication.data.model

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Harita kütüphanesinden bağımsız konum modeli (veri katmanı harita SDK'sına bağımlı olmasın diye). */
data class GeoPoint(val latitude: Double, val longitude: Double) {

    /** İki nokta arası yaklaşık mesafe (metre, haversine). Sunucudaki hesapla aynı formül. */
    fun distanceTo(other: GeoPoint): Double {
        val lat1 = Math.toRadians(latitude)
        val lat2 = Math.toRadians(other.latitude)
        val dLat = lat2 - lat1
        val dLon = Math.toRadians(other.longitude - longitude)
        val a = sin(dLat / 2).pow(2) + cos(lat1) * cos(lat2) * sin(dLon / 2).pow(2)
        return 2 * EARTH_RADIUS_M * asin(sqrt(a))
    }

    private companion object {
        const val EARTH_RADIUS_M = 6_371_008.8
    }
}
