package com.example.myapplication.data.repository

import com.example.myapplication.data.model.GeoPoint
import com.example.myapplication.data.model.Hazard
import com.example.myapplication.data.model.NearbyHazard
import com.example.myapplication.data.model.NewHazard
import com.example.myapplication.data.remote.ApiError
import com.example.myapplication.data.remote.ApiResult
import com.example.myapplication.data.remote.SafeZoneApi
import com.example.myapplication.data.remote.apiCall
import com.example.myapplication.data.remote.apiCallWithRetry
import com.example.myapplication.data.remote.toDto
import com.example.myapplication.data.remote.toModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * GERÇEK: Tehlikeleri FastAPI sunucusundan okur ve oraya yazar.
 * [api] null ise adres tanımlı değildir; hiçbir istek atılmaz, her çağrı NotConfigured döner.
 * Uygulama içinde örnek/sahte tehlike üretilmez: liste sadece sunucu yanıtından dolar.
 */
class ApiHazardRepository(
    private val api: SafeZoneApi?,
    override val serverAddress: String?,
    private val now: () -> Long = System::currentTimeMillis,
) : HazardRepository {

    private val _serverStatus = MutableStateFlow(if (api == null) ApiStatus.NotConfigured else ApiStatus.Unknown)
    override val serverStatus: StateFlow<ApiStatus> = _serverStatus

    private val _hazards = MutableStateFlow(
        HazardListState(error = if (api == null) ApiError.NotConfigured else null),
    )
    override val hazards: StateFlow<HazardListState> = _hazards

    override suspend fun checkConnection(): ApiResult<ServerHealth> {
        val result = call("GET /health", retry = true) { api ->
            api.health().let { ServerHealth(it.status == "ok", it.modelLoaded, it.database, it.region) }
        }
        if (result is ApiResult.Success) _serverStatus.value = ApiStatus.Connected(now(), result.value)
        return result
    }

    override suspend fun refresh(): ApiResult<List<Hazard>> {
        _hazards.update { it.copy(isLoading = true) }
        val result = call("GET /hazards", retry = true) { api ->
            val response = api.listHazards()
            response.total to response.items.map { it.toModel() }
        }
        _hazards.update { state ->
            when (result) {
                is ApiResult.Success -> HazardListState(
                    items = result.value.second,
                    total = result.value.first,
                    loadedAtMillis = now(),
                )
                // Son başarılı liste korunur; ekran hatayı ve eski veri uyarısını gösterir.
                is ApiResult.Failure -> state.copy(isLoading = false, error = result.error)
            }
        }
        return result.map { it.second }
    }

    override suspend fun nearby(center: GeoPoint, radiusMeters: Double): ApiResult<List<NearbyHazard>> =
        call("GET /hazards/nearby", retry = true) { api ->
            api.nearbyHazards(center.latitude, center.longitude, radiusMeters).items.map { it.toModel() }
        }

    override suspend fun snapToRoad(point: GeoPoint): ApiResult<Pair<GeoPoint, Double>> =
        call("GET /route/snap", retry = true) { api ->
            api.snapToRoad(point.latitude, point.longitude).let { GeoPoint(it.latitude, it.longitude) to it.distanceM }
        }

    /** POST tekrar denenmez: sunucu kaydı almış ama yanıt kaybolmuşsa çift kayıt oluşur. */
    override suspend fun create(hazard: NewHazard): ApiResult<Hazard> =
        call("POST /hazards", retry = false) { api -> api.createHazard(hazard.toDto()).toModel() }

    /** Her çağrının sonucu sunucu durumunu da günceller (Ayarlar ekranı bunu gösterir). */
    private suspend fun <T> call(name: String, retry: Boolean, block: suspend (SafeZoneApi) -> T): ApiResult<T> {
        val api = api ?: return ApiResult.Failure(ApiError.NotConfigured)
        val result = if (retry) apiCallWithRetry(name) { block(api) } else apiCall(name) { block(api) }
        val previousHealth = (_serverStatus.value as? ApiStatus.Connected)?.health
        _serverStatus.value = when (result) {
            is ApiResult.Success -> ApiStatus.Connected(now(), previousHealth)
            // 4xx: sunucu yanıt verdi, bağlantı var; sadece istek reddedildi.
            is ApiResult.Failure -> if ((result.error as? ApiError.Http)?.code in 400..499) {
                ApiStatus.Connected(now(), previousHealth)
            } else {
                ApiStatus.Failed(result.error, now())
            }
        }
        return result
    }
}

private inline fun <T, R> ApiResult<T>.map(transform: (T) -> R): ApiResult<R> = when (this) {
    is ApiResult.Success -> ApiResult.Success(transform(value))
    is ApiResult.Failure -> this
}
