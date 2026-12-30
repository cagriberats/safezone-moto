package com.example.myapplication.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.myapplication.data.model.ConnectionStatus
import com.example.myapplication.data.remote.ApiConfig
import com.example.myapplication.data.repository.ApiStatus
import com.example.myapplication.data.repository.HazardRepository
import com.example.myapplication.data.repository.LocationRepository
import com.example.myapplication.data.repository.SensorRepository
import com.example.myapplication.data.system.PermissionStatusProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SettingsUiState(
    val deviceName: String? = null,
    val sensorStatus: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    val bluetoothPermission: Boolean = false,
    val gpsStatus: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    val locationPermission: Boolean = false,
    val serverAddress: String? = null,
    val serverStatus: ApiStatus = ApiStatus.Unknown,
    val isCheckingServer: Boolean = false,
    /** true: emülatör adresi (10.0.2.2), false: fiziksel cihaz adresi kullanılıyor. */
    val isEmulator: Boolean = ApiConfig.target == ApiConfig.Target.EMULATOR,
)

private data class Permissions(val bluetooth: Boolean, val location: Boolean)

class SettingsViewModel(
    sensorRepository: SensorRepository,
    private val locationRepository: LocationRepository,
    private val hazardRepository: HazardRepository,
    private val permissionStatusProvider: PermissionStatusProvider,
) : ViewModel() {

    private val permissions = MutableStateFlow(readPermissions())
    private val isChecking = MutableStateFlow(false)

    val uiState: StateFlow<SettingsUiState> = combine(
        combine(sensorRepository.deviceName, sensorRepository.status, ::Pair),
        locationRepository.status,
        hazardRepository.serverStatus,
        isChecking,
        permissions,
    ) { (device, sensor), gps, server, checking, perms ->
        SettingsUiState(
            deviceName = device,
            sensorStatus = sensor,
            bluetoothPermission = perms.bluetooth,
            gpsStatus = gps,
            locationPermission = perms.location,
            serverAddress = hazardRepository.serverAddress,
            serverStatus = server,
            isCheckingServer = checking,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    /** Kullanıcı sistem ayarlarından izin değiştirip dönerse güncellemek için. */
    fun refreshPermissions() {
        permissions.value = readPermissions()
        // İzin yeni verildiyse ve konum isteyen bir ekran açıksa GPS'i başlat.
        locationRepository.retry()
    }

    /** GET / ile sunucuya erişimi dener. Ekran açılınca ve butonla çağrılır. */
    fun checkServer() {
        if (isChecking.value || hazardRepository.serverStatus.value == ApiStatus.NotConfigured) return
        isChecking.value = true
        viewModelScope.launch {
            try {
                hazardRepository.checkConnection()
            } finally {
                isChecking.value = false
            }
        }
    }

    private fun readPermissions() = Permissions(
        bluetooth = permissionStatusProvider.hasBluetoothPermission(),
        location = permissionStatusProvider.hasLocationPermission(),
    )
}
