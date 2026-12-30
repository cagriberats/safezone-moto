package com.example.myapplication.data.navigation

import com.example.myapplication.data.model.GeoPoint

enum class RouteKind { FASTEST, SAFEST }

/** Sunucunun hesapladığı bir rota. Süre hız sınırlarından tahmindir; canlı trafik yoktur. */
data class Route(
    val points: List<GeoPoint>,
    val distanceM: Double,
    val durationS: Double,
    /** Rotadaki her tehlikenin başlangıçtan uzaklığı (metre), artan sırada. */
    val hazardOffsetsM: List<Double>,
    val toll: Boolean,
) {
    val hazardCount: Int get() = hazardOffsetsM.size
}

data class RoutePlan(
    val fastest: Route,
    val safest: Route,
    /** En hızlı yol zaten en güvenli yol. */
    val same: Boolean,
) {
    fun route(kind: RouteKind): Route = if (kind == RouteKind.FASTEST) fastest else safest
}

/** Rotanın geri kalanı. */
data class RouteRemaining(val distanceM: Double, val durationS: Double, val hazards: Int)
