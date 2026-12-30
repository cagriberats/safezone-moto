package com.example.myapplication.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * FastAPI JSON modelleriyle BİRE BİR eşleşen sınıflar (hazards/schemas.py).
 * Alan adları @SerialName ile sunucudaki snake_case adlarla aynı tutulur.
 * Bu sınıflar sadece ağ katmanında kullanılır; ekranlar data.model.Hazard'ı görür.
 */

@Serializable
enum class HazardTypeDto {
    @SerialName("pothole") POTHOLE,
    @SerialName("rough_road") ROUGH_ROAD,
    @SerialName("other") OTHER,
}

@Serializable
enum class HazardSourceDto {
    @SerialName("user_report") USER_REPORT,
    @SerialName("model_detection") MODEL_DETECTION,
    @SerialName("test") TEST,
}

/**
 * POST /hazards gövdesi (HazardCreate).
 * Sunucu bilinmeyen alanı reddeder (extra="forbid"), bu yüzden burada sadece bu 6 alan var.
 * null alanlar JSON'a hiç yazılmaz (Json { explicitNulls = false }).
 */
@Serializable
data class HazardCreateDto(
    val latitude: Double,
    val longitude: Double,
    val speed: Double? = null,
    @SerialName("hazard_type") val hazardType: HazardTypeDto,
    @SerialName("prediction_score") val predictionScore: Double? = null,
    val source: HazardSourceDto,
)

/** Sunucudaki bir kayıt (HazardOut). */
@Serializable
data class HazardDto(
    val id: Long,
    val latitude: Double,
    val longitude: Double,
    val speed: Double? = null,
    @SerialName("hazard_type") val hazardType: HazardTypeDto,
    @SerialName("prediction_score") val predictionScore: Double? = null,
    /** ISO 8601, ör. "2026-12-07T20:16:58.618641Z". */
    @SerialName("created_at") val createdAt: String,
    val source: HazardSourceDto,
    @SerialName("cluster_id") val clusterId: Long? = null,
)

/** GET /hazards yanıtı (HazardListResponse). */
@Serializable
data class HazardListResponseDto(
    val total: Int,
    val count: Int,
    val items: List<HazardDto>,
)

/** GET /hazards/nearby içindeki kayıt (NearbyHazard = HazardOut + distance_m). */
@Serializable
data class NearbyHazardDto(
    val id: Long,
    val latitude: Double,
    val longitude: Double,
    val speed: Double? = null,
    @SerialName("hazard_type") val hazardType: HazardTypeDto,
    @SerialName("prediction_score") val predictionScore: Double? = null,
    @SerialName("created_at") val createdAt: String,
    val source: HazardSourceDto,
    @SerialName("cluster_id") val clusterId: Long? = null,
    @SerialName("distance_m") val distanceM: Double,
)

/** GET /hazards/nearby yanıtı (NearbyHazardResponse). */
@Serializable
data class NearbyHazardResponseDto(
    val latitude: Double,
    val longitude: Double,
    @SerialName("radius_m") val radiusM: Double,
    val count: Int,
    val items: List<NearbyHazardDto>,
)

/** GET /health yanıtı: {"status":"ok","model_loaded":true,"database":"ok","region":"Kocaeli","time":"..."}. */
@Serializable
data class HealthDto(
    val status: String,
    @SerialName("model_loaded") val modelLoaded: Boolean,
    val database: String,
    val region: String? = null,
)

/** POST /predict içindeki bir örnek. Alan adları sunucudaki SensorSample ile aynı (camelCase). */
@Serializable
data class PredictSampleDto(
    val accelerometerX: Double,
    val accelerometerY: Double,
    val accelerometerZ: Double,
    val gyroX: Double,
    val gyroY: Double,
    val gyroZ: Double,
)

/** POST /predict gövdesi. [speed]: m/sn (eğitim verisindeki birim; bkz. RoadAnalysis notları). */
@Serializable
data class PredictRequestDto(val speed: Double, val samples: List<PredictSampleDto>)

/** POST /predict yanıtı. [confidence]: tahmin edilen sınıfın olasılığı, 0..100. */
@Serializable
data class PredictResponseDto(val prediction: Int, val result: String, val confidence: Double)
