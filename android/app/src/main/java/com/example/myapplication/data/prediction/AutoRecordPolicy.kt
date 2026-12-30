package com.example.myapplication.data.prediction

import com.example.myapplication.data.model.GeoPoint

/** Otomatik kaydın neden yapılmadığı (ekranda gösterilir). */
enum class AutoRecordSkip { LOW_CONFIDENCE, TOO_SLOW, NO_LOCATION, STALE_LOCATION, OUTSIDE_REGION, COOLDOWN, TOO_CLOSE }

/**
 * Model "yol anomalisi" dediğinde otomatik tehlike kaydı açılıp açılmayacağına karar verir.
 * Model deneysel olduğu için yanlış alarmların haritayı doldurmaması amacıyla sıkı tutulur.
 */
class AutoRecordPolicy(
    val minConfidencePct: Double = 80.0,
    val minSpeedKmh: Double = 10.0,
    val maxLocationAgeMs: Long = 5_000,
    val cooldownMs: Long = 15_000,
    val minDistanceM: Double = 30.0,
) {
    private var lastRecordAt: Long? = null
    private var lastRecordLocation: GeoPoint? = null

    /** null: kayıt yapılabilir. */
    fun check(
        confidencePct: Double,
        speedKmh: Double,
        location: GeoPoint?,
        locationAtMillis: Long?,
        inRegion: (GeoPoint) -> Boolean,
        now: Long,
    ): AutoRecordSkip? = when {
        confidencePct < minConfidencePct -> AutoRecordSkip.LOW_CONFIDENCE
        speedKmh < minSpeedKmh -> AutoRecordSkip.TOO_SLOW
        location == null || locationAtMillis == null -> AutoRecordSkip.NO_LOCATION
        now - locationAtMillis > maxLocationAgeMs -> AutoRecordSkip.STALE_LOCATION
        !inRegion(location) -> AutoRecordSkip.OUTSIDE_REGION
        lastRecordAt?.let { now - it < cooldownMs } == true -> AutoRecordSkip.COOLDOWN
        lastRecordLocation?.let { it.distanceTo(location) < minDistanceM } == true -> AutoRecordSkip.TOO_CLOSE
        else -> null
    }

    /** Kayıt sunucuya gerçekten yazılınca çağrılır. */
    fun onRecorded(location: GeoPoint, now: Long) {
        lastRecordAt = now
        lastRecordLocation = location
    }
}
