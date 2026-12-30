package com.example.myapplication.ui.map

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.myapplication.data.model.ConnectionStatus
import com.example.myapplication.data.model.GeoPoint
import com.example.myapplication.data.model.HazardSource
import com.example.myapplication.data.model.HazardType
import com.example.myapplication.data.model.NearbyHazard
import com.example.myapplication.data.model.NewHazard
import com.example.myapplication.data.navigation.NavigationState
import com.example.myapplication.data.navigation.RouteNavigator
import com.example.myapplication.data.region.ServiceRegion
import com.example.myapplication.data.ride.RideMarks
import com.example.myapplication.data.remote.ApiError
import com.example.myapplication.data.remote.ApiResult
import com.example.myapplication.data.repository.HazardListState
import com.example.myapplication.data.repository.HazardRepository
import com.example.myapplication.data.repository.LocationRepository
import com.example.myapplication.data.system.PermissionStatusProvider
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** GET /hazards/nearby sonucu. */
sealed interface NearbyState {
    /** Konum henüz yok, sorgu yapılmadı. */
    data object WaitingForLocation : NearbyState

    /** Kullanıcı Kocaeli dışında: sorgu yapılmaz (sunucu zaten bölge dışını döndürmez). */
    data object OutsideRegion : NearbyState
    data object Loading : NearbyState
    data class Loaded(val items: List<NearbyHazard>) : NearbyState
    data class Failed(val error: ApiError) : NearbyState
}

/** "Test kaydı gönder" butonunun durumu. */
sealed interface SendState {
    data object Idle : SendState
    data object Sending : SendState
    data class Sent(val id: Long) : SendState
    data class Failed(val error: ApiError) : SendState
}

/** Haritaya uzun basarak çukur ekleme. */
sealed interface AddHazardState {
    data object Idle : AddHazardState
    data object Saving : AddHazardState
    data class Added(val id: Long) : AddHazardState

    /** Basılan yerin yakınında araç yolu yok; yolda olmayan çukur rotayı etkilemez. */
    data class NoRoad(val distanceM: Int) : AddHazardState
    data class Failed(val error: ApiError) : AddHazardState
}

data class MapUiState(
    val hasLocationPermission: Boolean = false,
    val locationStatus: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    val userLocation: GeoPoint? = null,
    /** Haritadaki marker'lar: sadece sunucudan gelen kayıtlar. */
    val hazards: HazardListState = HazardListState(),
    val nearby: NearbyState = NearbyState.WaitingForLocation,
    val testSend: SendState = SendState.Idle,
    /** null: konum yok. false: Kocaeli dışında (GPS çalışır, kayıt oluşturulamaz). */
    val isInRegion: Boolean? = null,
    /** Sunucu art arda başarısızsa bir sonraki otomatik denemeye kalan süre (sn); yoksa null. */
    val nextAutoRetrySeconds: Int? = null,
)

private data class LocalState(
    val nearby: NearbyState = NearbyState.WaitingForLocation,
    val testSend: SendState = SendState.Idle,
    val nextAutoRetrySeconds: Int? = null,
)

/**
 * Harita açıkken GPS'i çalıştırır; ekran görünürken tehlikeleri sunucudan düzenli yeniler.
 * - Açılışta ve her [REFRESH_INTERVAL_MS] ms'de: GET /hazards + GET /hazards/nearby
 * - Sunucuya ulaşılamazsa bekleme her seferinde iki katına çıkar, en fazla [MAX_BACKOFF_MS] (sınırsız istek yok).
 * - Konum [NEARBY_REQUERY_DISTANCE_M] metreden fazla değişince: sadece nearby
 * - Ekran arka plana geçince yenileme durur.
 * Sunucu yanıt vermese de harita ve GPS etkilenmez: istekler ayrı coroutine'de, hatalar ekranda mesaj olur.
 */
class MapViewModel(
    private val locationRepository: LocationRepository,
    private val hazardRepository: HazardRepository,
    private val permissions: PermissionStatusProvider,
    val navigator: RouteNavigator,
    /** Sürüşte "bildir" denen, türü henüz sorulmamış yerler. */
    val rideMarks: RideMarks,
    /** Hizmet bölgesi (Kocaeli): harita sınırı ve kayıt izni için. */
    val region: ServiceRegion,
) : ViewModel() {

    val navigation: StateFlow<NavigationState> = navigator.state

    private val _addHazard = MutableStateFlow<AddHazardState>(AddHazardState.Idle)
    val addHazard: StateFlow<AddHazardState> = _addHazard

    private val hasPermission = MutableStateFlow(permissions.hasLocationPermission())
    private val local = MutableStateFlow(LocalState())

    val uiState: StateFlow<MapUiState> = combine(
        hasPermission,
        locationRepository.status,
        locationRepository.location,
        hazardRepository.hazards,
        local,
    ) { permission, status, location, hazards, local ->
        MapUiState(
            hasLocationPermission = permission,
            locationStatus = status,
            userLocation = location,
            hazards = hazards,
            nearby = local.nearby,
            testSend = local.testSend,
            isInRegion = location?.let(region::contains),
            nextAutoRetrySeconds = local.nextAutoRetrySeconds,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MapUiState())

    private var refreshJob: Job? = null
    private var lastNearbyCenter: GeoPoint? = null

    init {
        locationRepository.start(LOCATION_CLIENT)
    }

    /** Ekran görünür olunca (onResume) çağrılır. */
    fun onScreenVisible() {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            launch {
                var failures = 0
                while (true) {
                    local.update { it.copy(nextAutoRetrySeconds = null) }
                    failures = if (refreshAll()) 0 else failures + 1
                    val wait = nextDelayMs(failures)
                    if (failures > 0) local.update { it.copy(nextAutoRetrySeconds = (wait / 1000).toInt()) }
                    delay(wait)
                }
            }
            // Konum belirgin şekilde değişince yakındaki tehlikeleri yeniden sor.
            launch {
                locationRepository.location.filterNotNull().collect { point ->
                    val last = lastNearbyCenter
                    if (last == null || last.distanceTo(point) > NEARBY_REQUERY_DISTANCE_M) {
                        refreshNearby(point)
                    }
                }
            }
        }
    }

    /** Ekran arka plana geçince (onPause) çağrılır. */
    fun onScreenHidden() {
        refreshJob?.cancel()
        refreshJob = null
    }

    /** "Yenile" / "Tekrar dene" butonu. */
    fun refreshNow() {
        viewModelScope.launch { refreshAll() }
    }

    /** Geliştirme: bulunduğun konuma source="test" çukur kaydı gönderir. Kocaeli dışındaysan gönderilmez. */
    fun sendTestHazard() {
        val location = locationRepository.location.value ?: return
        if (!region.contains(location)) return
        if (local.value.testSend == SendState.Sending) return
        local.update { it.copy(testSend = SendState.Sending) }
        viewModelScope.launch {
            val result = hazardRepository.create(
                NewHazard(
                    type = HazardType.POTHOLE,
                    source = HazardSource.TEST,
                    location = location,
                    speedKmh = locationRepository.speedKmh.value?.toDouble(),
                ),
            )
            local.update {
                it.copy(
                    testSend = when (result) {
                        is ApiResult.Success -> SendState.Sent(result.value.id)
                        is ApiResult.Failure -> SendState.Failed(result.error)
                    },
                )
            }
            // Kayıt başarılıysa haritada görünmesi için hemen yenile.
            if (result is ApiResult.Success) refreshAll()
        }
    }

    /** Uzun basılan yere, en yakın yolun tam üstüne çukur ekler (source="test": elle eklenen deneme kaydı). */
    fun addPothole(point: GeoPoint) {
        if (_addHazard.value == AddHazardState.Saving) return
        _addHazard.value = AddHazardState.Saving
        viewModelScope.launch {
            _addHazard.value = when (val road = hazardRepository.snapToRoad(point)) {
                is ApiResult.Failure -> AddHazardState.Failed(road.error)
                is ApiResult.Success -> {
                    val (onRoad, distance) = road.value
                    if (distance > MAX_ROAD_DISTANCE_M) {
                        AddHazardState.NoRoad(distance.toInt())
                    } else {
                        when (val r = hazardRepository.create(NewHazard(HazardType.POTHOLE, HazardSource.TEST, onRoad))) {
                            is ApiResult.Failure -> AddHazardState.Failed(r.error)
                            is ApiResult.Success -> AddHazardState.Added(r.value.id)
                        }
                    }
                }
            }
            // Liste yenilenince harita ve açık rota da güncellenir.
            if (_addHazard.value is AddHazardState.Added) refreshAll()
        }
    }

    fun dismissAddHazard() {
        if (_addHazard.value != AddHazardState.Saving) _addHazard.value = AddHazardState.Idle
    }

    fun dismissTestResult() {
        local.update { it.copy(testSend = SendState.Idle) }
    }

    /** İzin penceresi kapandıktan veya ekrana geri dönüldükten sonra çağrılır. */
    fun onPermissionChanged() {
        hasPermission.value = permissions.hasLocationPermission()
        locationRepository.retry()
    }

    /** true: liste alındı. Alınamazsa nearby hiç denenmez (aynı hatayı iki kez beklememek için). */
    private suspend fun refreshAll(): Boolean {
        val list = hazardRepository.refresh()
        if (list is ApiResult.Failure) {
            if (local.value.nearby !is NearbyState.OutsideRegion) {
                local.update { it.copy(nearby = NearbyState.Failed(list.error)) }
            }
            return false
        }
        locationRepository.location.value?.let { refreshNearby(it) }
        return true
    }

    private suspend fun refreshNearby(center: GeoPoint) {
        lastNearbyCenter = center
        if (!region.contains(center)) {
            local.update { it.copy(nearby = NearbyState.OutsideRegion) }
            return
        }
        // İlk sorguda "yükleniyor" göster; sonraki yenilemelerde eski liste ekranda kalsın.
        if (local.value.nearby !is NearbyState.Loaded) {
            local.update { it.copy(nearby = NearbyState.Loading) }
        }
        val result = hazardRepository.nearby(center, NEARBY_RADIUS_M)
        local.update {
            it.copy(
                nearby = when (result) {
                    is ApiResult.Success -> NearbyState.Loaded(result.value)
                    is ApiResult.Failure -> NearbyState.Failed(result.error)
                },
            )
        }
    }

    override fun onCleared() {
        locationRepository.stop(LOCATION_CLIENT)
    }

    companion object {
        private const val LOCATION_CLIENT = "map"
        const val NEARBY_RADIUS_M = 1_000.0
        private const val MAX_ROAD_DISTANCE_M = 100.0
        private const val NEARBY_REQUERY_DISTANCE_M = 100.0
        private const val REFRESH_INTERVAL_MS = 30_000L
        private const val MAX_BACKOFF_MS = 5 * 60_000L

        /** 0 hata: 30 sn; sonra 60, 120, 240 sn, en fazla 5 dk. */
        internal fun nextDelayMs(consecutiveFailures: Int): Long =
            if (consecutiveFailures <= 0) REFRESH_INTERVAL_MS
            else minOf(REFRESH_INTERVAL_MS shl minOf(consecutiveFailures, 5), MAX_BACKOFF_MS)
    }
}
