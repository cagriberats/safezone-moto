package com.example.myapplication.data.navigation

import com.example.myapplication.data.model.GeoPoint
import com.example.myapplication.data.model.HazardType
import com.example.myapplication.data.region.ServiceRegion
import com.example.myapplication.data.remote.ApiError
import com.example.myapplication.data.remote.ApiResult
import com.example.myapplication.data.remote.RouteRequestDto
import com.example.myapplication.data.remote.SafeZoneApi
import com.example.myapplication.data.remote.apiCall
import com.example.myapplication.data.remote.toDto
import com.example.myapplication.data.remote.toModel
import com.example.myapplication.data.repository.HazardListState
import com.example.myapplication.data.repository.LocationRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface RouteError {
    data object NoLocation : RouteError
    data object OutsideRegion : RouteError

    /** Sunucu 404: yakında yol yok / rota yok (ya da sunucu /route içermeyen eski sürüm). */
    data object NotFound : RouteError
    data class Api(val error: ApiError) : RouteError
}

data class NavigationState(
    val destination: GeoPoint? = null,
    val plan: RoutePlan? = null,
    val selected: RouteKind = RouteKind.SAFEST,
    val loading: Boolean = false,
    val error: RouteError? = null,
    /** Kullanıcı "Başlat"a bastı: konum rotada izleniyor. */
    val active: Boolean = false,
    val remaining: RouteRemaining? = null,
    /** Yoldan çıkma ya da yeni çukur yüzünden kaç kez yeniden hesaplandı. */
    val recalculations: Int = 0,
    val arrived: Boolean = false,
)

/**
 * Varış seçimi, iki rota ve sürüş sırasında takip. Uygulama ömrü boyunca yaşar: harita ekranından
 * çıkıp Ana ekrana dönmek rotayı iptal etmez. Yazılı/sesli yol tarifi bilerek yoktur.
 */
class RouteNavigator(
    private val scope: CoroutineScope,
    private val api: SafeZoneApi?,
    private val locationRepository: LocationRepository,
    hazards: Flow<HazardListState>,
    private val region: () -> ServiceRegion,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow(NavigationState())
    val state: StateFlow<NavigationState> = _state

    private var request: Job? = null
    private var tracker: RouteTracker? = null
    private var watcher: Job? = null
    private var offRoute = false
    private var lastRecalculationAt = 0L
    private var headingFrom: GeoPoint? = null
    private var heading: Double? = null

    init {
        scope.launch { locationRepository.location.filterNotNull().collect(::onLocation) }
        // Çukur listesi değişince (yeni kayıt, otomatik tespit) mevcut rota eskimiştir.
        // "Diğer tehlike" rotayı etkilemez (sunucu da hesaba katmaz).
        scope.launch {
            hazards.filter { it.loadedAtMillis != null }
                .map { list -> list.items.filter { it.type != HazardType.OTHER }.mapTo(HashSet()) { it.id } as Set<Long> }
                .distinctUntilChanged()
                .collect { if (_state.value.plan != null) recalculate() }
        }
    }

    fun setDestination(point: GeoPoint) {
        stopTracking()
        _state.value = NavigationState(destination = point, selected = _state.value.selected)
        calculate()
    }

    fun select(kind: RouteKind) = _state.update { if (it.active) it else it.copy(selected = kind) }

    fun retry() = calculate()

    fun start() {
        val s = _state.value
        val plan = s.plan ?: return
        if (s.active) return
        locationRepository.start(LOCATION_CLIENT)
        val t = RouteTracker(plan.route(s.selected))
        tracker = t
        offRoute = false
        // Konum değişmese bile (araç durdu) yoldan çıkma ve başarısız istek burada yakalanır.
        watcher?.cancel()
        watcher = scope.launch {
            while (true) {
                delay(1_000)
                val busy = _state.value.loading
                if (offRoute && !busy && now() - lastRecalculationAt >= RECALCULATE_INTERVAL_MS) recalculate()
            }
        }
        val remaining = locationRepository.location.value?.let { t.update(it).remaining }
        _state.update { it.copy(active = true, remaining = remaining, recalculations = 0, arrived = false) }
    }

    /** Rotayı tamamen kapatır. */
    fun cancel() {
        request?.cancel()
        stopTracking()
        _state.value = NavigationState(selected = _state.value.selected)
    }

    private fun stopTracking() {
        if (_state.value.active) locationRepository.stop(LOCATION_CLIENT)
        tracker = null
        watcher?.cancel()
        watcher = null
        offRoute = false
    }

    private fun onLocation(point: GeoPoint) {
        val from = headingFrom
        when {
            from == null -> headingFrom = point
            from.distanceTo(point) >= HEADING_STEP_M -> {
                heading = RouteTracker.bearing(from, point)
                headingFrom = point
            }
        }
        if (!_state.value.active) return
        val progress = tracker?.update(point) ?: return
        _state.update { it.copy(remaining = progress.remaining) }
        offRoute = progress.offRoute
        if (progress.arrived) {
            request?.cancel()
            stopTracking()
            _state.update { it.copy(active = false, plan = null, loading = false, error = null, remaining = null, arrived = true) }
        }
    }

    private fun recalculate() {
        lastRecalculationAt = now()
        calculate()
    }

    private fun calculate() {
        val destination = _state.value.destination ?: return
        val origin = locationRepository.location.value
        val blocked = when {
            api == null -> RouteError.Api(ApiError.NotConfigured)
            origin == null -> RouteError.NoLocation
            !region().contains(origin) || !region().contains(destination) -> RouteError.OutsideRegion
            else -> null
        }
        if (blocked != null || api == null || origin == null) {
            _state.update { it.copy(loading = false, error = blocked) }
            return
        }
        request?.cancel()
        _state.update { it.copy(loading = true, error = null) }
        request = scope.launch {
            val body = RouteRequestDto(
                origin = origin.toDto(),
                destination = destination.toDto(),
                // Duran araçta eski yön yanıltır: sadece sürüş sırasında gönder.
                heading = heading.takeIf { _state.value.active },
            )
            when (val result = apiCall("POST /route") { api.route(body).toModel() }) {
                is ApiResult.Failure -> _state.update { it.copy(loading = false, error = result.error.toRouteError()) }
                is ApiResult.Success -> onPlan(result.value)
            }
        }
    }

    private fun onPlan(plan: RoutePlan) {
        val s = _state.value
        if (!s.active) {
            _state.update { it.copy(plan = plan, loading = false) }
            return
        }
        val t = RouteTracker(plan.route(s.selected))
        tracker = t
        offRoute = false
        val remaining = locationRepository.location.value?.let { t.update(it).remaining }
        _state.update {
            it.copy(plan = plan, loading = false, remaining = remaining, recalculations = it.recalculations + 1)
        }
    }

    private fun ApiError.toRouteError(): RouteError =
        if ((this as? ApiError.Http)?.code == 404) RouteError.NotFound else RouteError.Api(this)

    private companion object {
        const val LOCATION_CLIENT = "navigation"
        const val HEADING_STEP_M = 8.0

        /** Sunucuya ulaşılamazsa da en fazla bu sıklıkta yeniden denenir. */
        const val RECALCULATE_INTERVAL_MS = 5_000L
    }
}
