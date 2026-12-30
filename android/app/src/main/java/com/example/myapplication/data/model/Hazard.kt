package com.example.myapplication.data.model

/** FastAPI'deki hazard_type değerleriyle bire bir: pothole / rough_road / other. */
enum class HazardType { POTHOLE, ROUGH_ROAD, OTHER }

/** Tehlikenin nereden geldiği (FastAPI'deki source: user_report / model_detection / test). */
enum class HazardSource {
    /** Kullanıcının Bildir ekranından gönderdiği. */
    USER_REPORT,

    /** İleride: XGBoost /predict sonucunun kaydedildiği. */
    MODEL_DETECTION,

    /** Geliştirme sırasında gönderilen deneme kaydı. */
    TEST,
}

/** Sunucudaki (SQLite) bir tehlike kaydı. Uygulama bu modeli sadece API yanıtından üretir. */
data class Hazard(
    /** Sunucunun verdiği id. */
    val id: Long,
    val type: HazardType,
    val source: HazardSource,
    /** Sunucunun kaydettiği zaman (created_at, UTC). */
    val timestampMillis: Long,
    val location: GeoPoint,
    /** Tespit anındaki hız (km/sa); bilinmiyorsa null. */
    val speedKmh: Double? = null,
    /** Model güven skoru 0..1; model tespiti değilse genelde null. */
    val confidence: Double? = null,
)

/** GET /hazards/nearby sonucu: tehlike + sorgu noktasına uzaklığı. */
data class NearbyHazard(val hazard: Hazard, val distanceMeters: Double)

/** POST /hazards ile gönderilecek yeni kayıt. Konum zorunlu (sunucu da zorunlu tutuyor). */
data class NewHazard(
    val type: HazardType,
    val source: HazardSource,
    val location: GeoPoint,
    val speedKmh: Double? = null,
    val confidence: Double? = null,
)
