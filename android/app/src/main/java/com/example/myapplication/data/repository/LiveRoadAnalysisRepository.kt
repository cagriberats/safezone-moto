package com.example.myapplication.data.repository

import android.content.SharedPreferences
import android.util.Log
import com.example.myapplication.data.model.GeoPoint
import com.example.myapplication.data.model.HazardSource
import com.example.myapplication.data.model.HazardType
import com.example.myapplication.data.model.NewHazard
import com.example.myapplication.data.model.RoadCondition
import com.example.myapplication.data.prediction.AutoRecordPolicy
import com.example.myapplication.data.prediction.BoardAxis
import com.example.myapplication.data.prediction.GravityEstimator
import com.example.myapplication.data.prediction.ModelSample
import com.example.myapplication.data.prediction.MountCalibration
import com.example.myapplication.data.prediction.PredictionWindow
import com.example.myapplication.data.prediction.Vec3
import com.example.myapplication.data.region.ServiceRegion
import com.example.myapplication.data.remote.ApiError
import com.example.myapplication.data.remote.ApiResult
import com.example.myapplication.data.remote.PredictRequestDto
import com.example.myapplication.data.remote.PredictSampleDto
import com.example.myapplication.data.remote.SafeZoneApi
import com.example.myapplication.data.remote.apiCall
import com.example.myapplication.data.sensor.ImuSample
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * GERÇEK: ESP32 örnekleri + GPS hızı ile FastAPI /predict çağırır; model "yol anomalisi" derse
 * [AutoRecordPolicy] koşulları sağlanınca model_detection kaydı açar.
 *
 * Özellik hesabı (std, ortalama, büyüklük) SUNUCUDA yapılır; uygulama sadece 10 örneği ve hızı
 * modelin eğitim birimlerinde gönderir: ivme g (iPhone işaret kuralı), açısal hız rad/sn, hız m/sn.
 */
class LiveRoadAnalysisRepository(
    private val scope: CoroutineScope,
    private val sensorRepository: SensorRepository,
    private val locationRepository: LocationRepository,
    private val hazardRepository: HazardRepository,
    private val api: SafeZoneApi?,
    private val region: () -> ServiceRegion,
    private val prefs: SharedPreferences,
    private val now: () -> Long = System::currentTimeMillis,
) : RoadAnalysisRepository {

    override val isDemo: Boolean = false

    private val _state = MutableStateFlow(loadState())
    override val state: StateFlow<RoadAnalysisState> = _state

    /** Son sonuç 5 sn'den eskiyse "bekleniyor"a döner (eski sonuç güncel gibi görünmesin). */
    override val condition: StateFlow<RoadCondition> = combine(_state, ticker()) { s, t ->
        val r = s.lastResult
        when {
            !s.running || r == null || t - r.atMillis > RESULT_TTL_MS -> RoadCondition.IDLE
            r.isAnomaly -> RoadCondition.POTHOLE
            else -> RoadCondition.NORMAL
        }
    }.stateIn(scope, SharingStarted.Eagerly, RoadCondition.IDLE)

    @Volatile private var running = false
    private val lock = Any()
    private val gravity = GravityEstimator()
    private val window = PredictionWindow()
    private val policy = AutoRecordPolicy()
    private val inFlight = AtomicBoolean(false)
    @Volatile private var calibration: MountCalibration? = null
    @Volatile private var lastLocation: GeoPoint? = null
    @Volatile private var lastLocationAt: Long? = null

    init {
        rebuildCalibration()
        // Örnekler her zaman dinlenir: kalibrasyon sürüş başlamadan (Sensör ekranında) yapılabilsin.
        // Tahmin ise sadece sürüş sırasında ([running]) yapılır.
        scope.launch { sensorRepository.samples.collect { onSample(it) } }
        scope.launch {
            locationRepository.location.collect { loc ->
                if (loc != null) {
                    lastLocation = loc
                    lastLocationAt = now()
                }
            }
        }
    }

    override fun start() {
        synchronized(lock) {
            if (running) return
            running = true
            window.reset()
        }
        _state.update { it.copy(running = true, block = AnalysisBlock.NO_SENSOR_DATA, lastResult = null, windowFill = 0) }
    }

    override fun stop() {
        synchronized(lock) {
            running = false
            window.reset()
        }
        _state.update { it.copy(running = false, block = AnalysisBlock.NOT_RUNNING, windowFill = 0) }
    }

    override fun setForwardAxis(axis: BoardAxis) {
        prefs.edit().putString(KEY_FORWARD, axis.name).apply()
        _state.update { it.copy(forwardAxis = axis) }
        rebuildCalibration()
    }

    override fun recalibrate() {
        prefs.edit().remove(KEY_UP).remove(KEY_GYRO_BIAS).apply()
        synchronized(lock) { gravity.reset() }
        _state.update { it.copy(up = null, gyroBiasDps = null) }
        rebuildCalibration()
    }

    override fun setAutoRecord(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO, enabled).apply()
        _state.update { it.copy(autoRecordEnabled = enabled) }
    }

    private fun onSample(sample: ImuSample) = synchronized(lock) { onSampleLocked(sample) }

    private fun onSampleLocked(sample: ImuSample) {
        if (_state.value.up == null) {
            gravity.add(sample)?.let { m ->
                prefs.edit()
                    .putString(KEY_UP, m.up.serialize())
                    .putString(KEY_GYRO_BIAS, m.gyroBiasDps.serialize())
                    .apply()
                _state.update { it.copy(up = m.up, gyroBiasDps = m.gyroBiasDps) }
                rebuildCalibrationLocked()
                Log.i(TAG, "Hareketsiz ölçüm: yukarı=${m.up} jiroskop sapması=${m.gyroBiasDps} °/sn")
            }
        }
        if (!running) return
        val cal = calibration ?: run {
            _state.update { it.copy(block = AnalysisBlock.CALIBRATING, windowFill = 0) }
            return
        }
        val modelSample = cal.toModelFrame(sample)
        val ready = window.add(sample.deviceTimeMs, modelSample)
        if (ready == null) {
            _state.update {
                it.copy(windowFill = window.fill, block = if (it.lastResult == null) AnalysisBlock.NO_SENSOR_DATA.takeIf { window.fill == 0 } else null)
            }
            return
        }
        val speedKmh = locationRepository.speedKmh.value?.toDouble()
        when {
            api == null -> _state.update { it.copy(block = AnalysisBlock.SERVER_NOT_CONFIGURED) }
            // Hız modelin girdisi: GPS hızı yoksa tahmin yapılmaz (uydurma hız kullanılmaz).
            speedKmh == null -> _state.update { it.copy(block = AnalysisBlock.NO_GPS_SPEED, windowFill = window.fill) }
            // Önceki istek bitmeden yenisini gönderme: sunucu yavaşsa istekler birikmesin.
            !inFlight.compareAndSet(false, true) -> Unit
            else -> scope.launch {
                try {
                    predict(api, ready, speedKmh)
                } finally {
                    inFlight.set(false)
                }
            }
        }
    }

    private suspend fun predict(api: SafeZoneApi, samples: List<ModelSample>, speedKmh: Double) {
        val body = PredictRequestDto(
            speed = speedKmh / 3.6,
            samples = samples.map { PredictSampleDto(it.ax, it.ay, it.az, it.gx, it.gy, it.gz) },
        )
        when (val r = apiCall("POST /predict") { api.predict(body) }) {
            is ApiResult.Failure -> _state.update { it.copy(lastError = r.error, block = null) }
            is ApiResult.Success -> {
                val result = PredictionResult(
                    isAnomaly = r.value.prediction == 1,
                    confidencePct = r.value.confidence,
                    speedKmh = speedKmh,
                    atMillis = now(),
                )
                _state.update {
                    it.copy(
                        lastResult = result, lastError = null, block = null,
                        predictions = it.predictions + 1,
                        anomalies = it.anomalies + if (result.isAnomaly) 1 else 0,
                    )
                }
                if (result.isAnomaly && _state.value.autoRecordEnabled) autoRecord(result)
            }
        }
    }

    private suspend fun autoRecord(result: PredictionResult) {
        val at = now()
        val location = lastLocation
        val skip = policy.check(
            confidencePct = result.confidencePct,
            speedKmh = result.speedKmh,
            location = location,
            locationAtMillis = lastLocationAt,
            inRegion = { region().contains(it) },
            now = at,
        )
        if (skip != null || location == null) {
            skip?.let { reason -> _state.update { it.copy(lastAutoRecord = AutoRecordOutcome.Skipped(reason, at)) } }
            return
        }
        // Yarış önlemi: istek sürerken ikinci bir anomali aynı yere kayıt açmasın.
        policy.onRecorded(location, at)
        val hazard = NewHazard(
            type = HazardType.POTHOLE,
            source = HazardSource.MODEL_DETECTION,
            location = location,
            speedKmh = result.speedKmh,
            confidence = (result.confidencePct / 100.0).coerceIn(0.0, 1.0),
        )
        val outcome = when (val r = hazardRepository.create(hazard)) {
            is ApiResult.Success -> AutoRecordOutcome.Created(r.value.id, now())
            is ApiResult.Failure -> AutoRecordOutcome.Failed(r.error, now())
        }
        _state.update {
            it.copy(
                lastAutoRecord = outcome,
                autoRecords = it.autoRecords + if (outcome is AutoRecordOutcome.Created) 1 else 0,
            )
        }
    }

    private fun rebuildCalibration() = synchronized(lock) { rebuildCalibrationLocked() }

    private fun rebuildCalibrationLocked() {
        val s = _state.value
        val forward = s.forwardAxis
        val up = s.up
        calibration = if (forward != null && up != null) {
            MountCalibration.create(up, forward, s.gyroBiasDps ?: Vec3(0.0, 0.0, 0.0))
        } else {
            null
        }
        val cal = when {
            forward == null -> CalibrationState.NEEDS_FORWARD_AXIS
            up == null -> CalibrationState.WAITING_FOR_STILLNESS
            calibration == null -> CalibrationState.INVALID_FORWARD_AXIS
            else -> CalibrationState.READY
        }
        window.reset()
        _state.update { it.copy(calibration = cal, windowFill = 0) }
    }

    private fun loadState(): RoadAnalysisState {
        val forward = prefs.getString(KEY_FORWARD, null)?.let { n -> BoardAxis.entries.firstOrNull { it.name == n } }
        return RoadAnalysisState(
            forwardAxis = forward,
            up = prefs.getString(KEY_UP, null)?.toVec3(),
            gyroBiasDps = prefs.getString(KEY_GYRO_BIAS, null)?.toVec3(),
            autoRecordEnabled = prefs.getBoolean(KEY_AUTO, true),
        )
    }

    private fun ticker() = flow {
        while (true) {
            emit(now())
            delay(1_000)
        }
    }

    private companion object {
        const val TAG = "SafeZoneAnalysis"
        const val RESULT_TTL_MS = 5_000L
        const val KEY_FORWARD = "mount_forward_axis"
        const val KEY_UP = "mount_up_vector"
        const val KEY_GYRO_BIAS = "gyro_bias_dps"

        fun Vec3.serialize() = "$x,$y,$z"
        fun String.toVec3(): Vec3? = split(',').mapNotNull { it.toDoubleOrNull() }
            .takeIf { it.size == 3 }?.let { Vec3(it[0], it[1], it[2]) }
        const val KEY_AUTO = "auto_record_enabled"
    }
}
