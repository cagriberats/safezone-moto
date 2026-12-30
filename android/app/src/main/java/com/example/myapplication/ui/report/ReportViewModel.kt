package com.example.myapplication.ui.report

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.myapplication.data.model.GeoPoint
import com.example.myapplication.data.model.HazardSource
import com.example.myapplication.data.model.HazardType
import com.example.myapplication.data.model.NewHazard
import com.example.myapplication.data.region.ServiceRegion
import com.example.myapplication.data.remote.ApiError
import com.example.myapplication.data.remote.ApiResult
import com.example.myapplication.data.repository.HazardRepository
import com.example.myapplication.data.repository.LocationRepository
import com.example.myapplication.data.system.PermissionStatusProvider
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

sealed interface ReportSendState {
    data object Idle : ReportSendState
    data object Sending : ReportSendState
    data class Sent(val type: HazardType, val id: Long) : ReportSendState
    data class Failed(val error: ApiError) : ReportSendState
}

/** Kullanıcı bildirimini POST /hazards ile source="user_report" olarak sunucuya gönderir. */
class ReportViewModel(
    private val hazardRepository: HazardRepository,
    private val locationRepository: LocationRepository,
    private val permissions: PermissionStatusProvider,
    /** Sadece Kocaeli içindeki konumlar için bildirim gönderilebilir (sunucu da kontrol eder). */
    val region: ServiceRegion,
) : ViewModel() {
    var selectedType by mutableStateOf<HazardType?>(null)
        private set
    var sendState by mutableStateOf<ReportSendState>(ReportSendState.Idle)
        private set
    var hasLocationPermission by mutableStateOf(permissions.hasLocationPermission())
        private set

    /** Sunucu konumsuz kayıt kabul etmez; bu ekran açıkken GPS çalışır. */
    val location: StateFlow<GeoPoint?> = locationRepository.location

    init {
        locationRepository.start(LOCATION_CLIENT)
    }

    fun selectType(type: HazardType) {
        selectedType = type
        if (sendState !is ReportSendState.Sending) sendState = ReportSendState.Idle
    }

    fun onPermissionChanged() {
        hasLocationPermission = permissions.hasLocationPermission()
        locationRepository.retry()
    }

    fun send() {
        val type = selectedType ?: return
        val point = location.value ?: return
        if (!region.contains(point)) return
        if (sendState is ReportSendState.Sending) return
        sendState = ReportSendState.Sending
        viewModelScope.launch {
            val result = hazardRepository.create(
                NewHazard(
                    type = type,
                    source = HazardSource.USER_REPORT,
                    location = point,
                    speedKmh = locationRepository.speedKmh.value?.toDouble(),
                ),
            )
            sendState = when (result) {
                is ApiResult.Success -> {
                    selectedType = null
                    ReportSendState.Sent(type, result.value.id)
                }
                is ApiResult.Failure -> ReportSendState.Failed(result.error)
            }
        }
    }

    override fun onCleared() {
        locationRepository.stop(LOCATION_CLIENT)
    }

    private companion object {
        const val LOCATION_CLIENT = "report"
    }
}
