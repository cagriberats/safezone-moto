package com.example.myapplication.data.remote

import com.example.myapplication.data.model.GeoPoint
import com.example.myapplication.data.navigation.Route
import com.example.myapplication.data.navigation.RoutePlan
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/* FastAPI /route modelleri (routing/router.py ile aynı). */

@Serializable
data class LatLonDto(val latitude: Double, val longitude: Double)

@Serializable
data class RouteRequestDto(
    val origin: LatLonDto,
    val destination: LatLonDto,
    /** Gidiş yönü (derece, kuzey=0); bilinmiyorsa gönderilmez. */
    val heading: Double? = null,
)

@Serializable
data class RouteDto(
    @SerialName("distance_m") val distanceM: Double,
    @SerialName("duration_s") val durationS: Double,
    @SerialName("hazard_offsets_m") val hazardOffsetsM: List<Double>,
    val toll: Boolean,
    /** [[enlem, boylam], ...] */
    val geometry: List<List<Double>>,
)

@Serializable
data class RouteResponseDto(val fastest: RouteDto, val safest: RouteDto, val same: Boolean)

@Serializable
data class SnapResponseDto(
    val latitude: Double,
    val longitude: Double,
    @SerialName("distance_m") val distanceM: Double,
)

internal fun GeoPoint.toDto() = LatLonDto(latitude, longitude)

/** Eksik/bozuk geometri IllegalArgumentException → ApiError.InvalidResponse. */
internal fun RouteDto.toModel(): Route {
    require(geometry.size >= 2 && geometry.all { it.size == 2 }) { "Rota geometrisi geçersiz" }
    return Route(
        points = geometry.map { (lat, lon) -> GeoPoint(lat, lon) },
        distanceM = distanceM,
        durationS = durationS,
        hazardOffsetsM = hazardOffsetsM,
        toll = toll,
    )
}

internal fun RouteResponseDto.toModel() = RoutePlan(fastest.toModel(), safest.toModel(), same)
