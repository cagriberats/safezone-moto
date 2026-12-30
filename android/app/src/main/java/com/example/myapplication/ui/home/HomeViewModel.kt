package com.example.myapplication.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.myapplication.data.model.ConnectionStatus
import com.example.myapplication.data.model.RoadCondition
import com.example.myapplication.data.repository.LocationRepository
import com.example.myapplication.data.repository.RoadAnalysisRepository
import com.example.myapplication.data.repository.SensorRepository
import com.example.myapplication.data.ride.RideMarks
import com.example.myapplication.data.sensor.SensorSource
import com.example.myapplication.data.system.PermissionStatusProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class HomeUiState(
    val isRiding: Boolean = false,
    val speedKmh: Float? = null,
    val gpsStatus: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    val sensorStatus: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    val roadCondition: RoadCondition = RoadCondition.IDLE,
    val isRoadDemo: Boolean = false,
)

class HomeViewModel(
    private val locationRepository: LocationRepository,
    private val sensorRepository: SensorRepository,
    private val roadAnalysisRepository: RoadAnalysisRepository,
    val rideMarks: RideMarks,
    private val permissions: PermissionStatusProvider,
) : ViewModel() {

    private val isRiding = MutableStateFlow(false)

    val uiState: StateFlow<HomeUiState> = combine(
        isRiding,
        locationRepository.speedKmh,
        locationRepository.status,
        sensorRepository.status,
        roadAnalysisRepository.condition,
    ) { riding, speed, gps, sensor, road ->
        HomeUiState(
            isRiding = riding,
            // Hız yalnızca sürüş sırasında ve GPS gerçekten verdiyse gösterilir.
            speedKmh = if (riding) speed else null,
            gpsStatus = gps,
            sensorStatus = sensor,
            roadCondition = road,
            isRoadDemo = riding && roadAnalysisRepository.isDemo,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    /** Sürüş için GPS ve (Bluetooth kaynağı seçiliyse) BLE izinleri var mı? */
    fun hasRidePermissions(): Boolean =
        permissions.hasLocationPermission() &&
            (sensorRepository.defaultSource != SensorSource.BLUETOOTH || permissions.hasBluetoothPermission())

    /** Mikrofon izni zorunlu değil: reddedilirse sürüş "bildir" komutu olmadan başlar. */
    fun hasMicrophonePermission(): Boolean = permissions.hasMicrophonePermission()

    /** Sensöre sürüş bağlandıysa sürüş bitince bağlantı da kapanır; kullanıcı elle bağladıysa dokunulmaz. */
    private var sensorConnectedByRide = false

    fun toggleRide() {
        if (isRiding.value) stopRide() else startRide()
    }

    private fun startRide() {
        locationRepository.start(LOCATION_CLIENT)
        if (!sensorRepository.stream.value.active) {
            sensorRepository.connect(sensorRepository.defaultSource)
            sensorConnectedByRide = true
        }
        roadAnalysisRepository.start()
        rideMarks.startRide()
        isRiding.value = true
    }

    private fun stopRide() {
        locationRepository.stop(LOCATION_CLIENT)
        roadAnalysisRepository.stop()
        rideMarks.stopRide()
        if (sensorConnectedByRide) {
            sensorRepository.disconnect()
            sensorConnectedByRide = false
        }
        isRiding.value = false
    }

    override fun onCleared() {
        if (isRiding.value) stopRide()
    }

    private companion object {
        const val LOCATION_CLIENT = "ride"
    }
}
