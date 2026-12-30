package com.example.myapplication.ui.sensor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.myapplication.data.prediction.BoardAxis
import com.example.myapplication.data.repository.RoadAnalysisRepository
import com.example.myapplication.data.repository.RoadAnalysisState
import com.example.myapplication.data.repository.SensorRepository
import com.example.myapplication.data.repository.SensorStreamState
import com.example.myapplication.data.sensor.SensorSource
import com.example.myapplication.data.system.PermissionStatusProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SensorUiState(
    val stream: SensorStreamState = SensorStreamState(),
    val analysis: RoadAnalysisState = RoadAnalysisState(),
    val sources: List<SensorSource> = emptyList(),
    val selectedSource: SensorSource = SensorSource.BLUETOOTH,
    val bluetoothPermission: Boolean = false,
    /** Toplam ivme geçmişi (g), en eski önce; sadece gerçek paketlerden. */
    val accelHistory: List<Float> = emptyList(),
    val nowMillis: Long = System.currentTimeMillis(),
)

class SensorViewModel(
    private val sensorRepository: SensorRepository,
    private val roadAnalysisRepository: RoadAnalysisRepository,
    private val permissions: PermissionStatusProvider,
) : ViewModel() {

    private val selectedSource = MutableStateFlow(sensorRepository.stream.value.source ?: sensorRepository.defaultSource)
    private val bluetoothPermission = MutableStateFlow(permissions.hasBluetoothPermission())
    private val history = MutableStateFlow<List<Float>>(emptyList())

    init {
        viewModelScope.launch {
            val buffer = ArrayDeque<Float>()
            sensorRepository.samples.collect { s ->
                buffer.addLast(s.accelMagnitudeG.toFloat())
                if (buffer.size > HISTORY_SIZE) buffer.removeFirst()
                history.value = buffer.toList()
            }
        }
    }

    private val clock = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(500)
        }
    }

    val uiState: StateFlow<SensorUiState> = combine(
        combine(sensorRepository.stream, roadAnalysisRepository.state, ::Pair),
        selectedSource,
        bluetoothPermission,
        history,
        clock,
    ) { (stream, analysis), source, btPerm, hist, now ->
        SensorUiState(
            stream = stream,
            analysis = analysis,
            sources = sensorRepository.availableSources,
            selectedSource = source,
            bluetoothPermission = btPerm,
            accelHistory = hist,
            nowMillis = now,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SensorUiState())

    fun selectSource(source: SensorSource) {
        selectedSource.value = source
        if (sensorRepository.stream.value.active) sensorRepository.connect(source)
    }

    fun connect() {
        history.value = emptyList()
        sensorRepository.connect(selectedSource.value)
    }

    fun disconnect() = sensorRepository.disconnect()

    /** İzin penceresi kapanınca ya da ekrana dönülünce. İzin yeni verildiyse ve bekleniyorsa tekrar bağlan. */
    fun refreshPermissions() {
        val granted = permissions.hasBluetoothPermission()
        val wasMissing = !bluetoothPermission.value
        bluetoothPermission.value = granted
        val stream = sensorRepository.stream.value
        if (granted && wasMissing && stream.active && stream.source == SensorSource.BLUETOOTH) {
            sensorRepository.connect(SensorSource.BLUETOOTH)
        }
    }

    fun setForwardAxis(axis: BoardAxis) = roadAnalysisRepository.setForwardAxis(axis)
    fun recalibrate() = roadAnalysisRepository.recalibrate()
    fun setAutoRecord(enabled: Boolean) = roadAnalysisRepository.setAutoRecord(enabled)

    private companion object {
        /** 20 Hz × 5 sn. */
        const val HISTORY_SIZE = 100
    }
}
