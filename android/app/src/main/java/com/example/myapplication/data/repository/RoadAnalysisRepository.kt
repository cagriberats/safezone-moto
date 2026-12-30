package com.example.myapplication.data.repository

import com.example.myapplication.data.model.RoadCondition
import com.example.myapplication.data.prediction.AutoRecordSkip
import com.example.myapplication.data.prediction.BoardAxis
import com.example.myapplication.data.prediction.Vec3
import com.example.myapplication.data.remote.ApiError
import kotlinx.coroutines.flow.StateFlow

enum class CalibrationState {
    /** Kullanıcı motosikletin ilerisine bakan kart eksenini seçmeli. */
    NEEDS_FORWARD_AXIS,

    /** Yukarı yönü ölçmek için cihazın ~2 sn hareketsiz kalması bekleniyor. */
    WAITING_FOR_STILLNESS,

    /** Seçilen ileri eksen ölçülen yukarı yönle aynı doğrultuda; başka eksen seçilmeli. */
    INVALID_FORWARD_AXIS,

    READY,
}

/** Tahmin neden yapılamıyor (sonuç yoksa ekranda gösterilir). */
enum class AnalysisBlock { NOT_RUNNING, NO_SENSOR_DATA, CALIBRATING, NO_GPS_SPEED, SERVER_NOT_CONFIGURED }

data class PredictionResult(
    val isAnomaly: Boolean,
    /** Tahmin edilen sınıfın olasılığı (0..100). */
    val confidencePct: Double,
    val speedKmh: Double,
    val atMillis: Long,
)

sealed interface AutoRecordOutcome {
    val atMillis: Long

    data class Created(val hazardId: Long, override val atMillis: Long) : AutoRecordOutcome
    data class Skipped(val reason: AutoRecordSkip, override val atMillis: Long) : AutoRecordOutcome
    data class Failed(val error: ApiError, override val atMillis: Long) : AutoRecordOutcome
}

data class RoadAnalysisState(
    val running: Boolean = false,
    val calibration: CalibrationState = CalibrationState.NEEDS_FORWARD_AXIS,
    val up: Vec3? = null,
    /** Hareketsizken ölçülen jiroskop sapması (°/sn); tahminden önce çıkarılır. */
    val gyroBiasDps: Vec3? = null,
    val forwardAxis: BoardAxis? = null,
    val windowFill: Int = 0,
    val block: AnalysisBlock? = AnalysisBlock.NOT_RUNNING,
    val lastResult: PredictionResult? = null,
    val lastError: ApiError? = null,
    val predictions: Int = 0,
    val anomalies: Int = 0,
    val autoRecordEnabled: Boolean = true,
    val autoRecords: Int = 0,
    val lastAutoRecord: AutoRecordOutcome? = null,
)

/**
 * Yol analizi: ESP32 verisi + GPS hızı → FastAPI /predict (XGBoost).
 * Model DENEYSEL kabul edilir (eğitim etiketleri sürüş bazında, olay bazında değil).
 */
interface RoadAnalysisRepository {
    val condition: StateFlow<RoadCondition>
    val state: StateFlow<RoadAnalysisState>

    /** true ise sonuçlar gerçek model yerine demo veridir. Gerçek sürümde false. */
    val isDemo: Boolean

    fun start()
    fun stop()

    fun setForwardAxis(axis: BoardAxis)

    /** Yukarı yönü yeniden ölç (cihaz hareketsizken). */
    fun recalibrate()

    fun setAutoRecord(enabled: Boolean)
}
