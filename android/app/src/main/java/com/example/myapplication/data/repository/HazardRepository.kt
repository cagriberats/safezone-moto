package com.example.myapplication.data.repository

import com.example.myapplication.data.model.GeoPoint
import com.example.myapplication.data.model.Hazard
import com.example.myapplication.data.model.NearbyHazard
import com.example.myapplication.data.model.NewHazard
import com.example.myapplication.data.remote.ApiError
import com.example.myapplication.data.remote.ApiResult
import kotlinx.coroutines.flow.StateFlow

/** Sunucuya son erişimin sonucu (Ayarlar ekranında gösterilir). */
sealed interface ApiStatus {
    /** Adres tanımlı değil; hiç istek atılmaz. */
    data object NotConfigured : ApiStatus

    /** Henüz istek yapılmadı. */
    data object Unknown : ApiStatus

    /** [health] sadece GET /health sonrası dolu; diğer başarılı isteklerde null olabilir. */
    data class Connected(val atMillis: Long, val health: ServerHealth? = null) : ApiStatus
    data class Failed(val error: ApiError, val atMillis: Long) : ApiStatus
}

/** GET /health sonucu. */
data class ServerHealth(val ok: Boolean, val modelLoaded: Boolean, val database: String, val region: String?)

/**
 * Sunucudan gelen son tehlike listesi.
 * Yenileme başarısız olursa son başarılı liste korunur, [error] dolar (ekran "eski veri" uyarısı gösterir).
 */
data class HazardListState(
    val items: List<Hazard> = emptyList(),
    /** Sunucudaki toplam kayıt (items en fazla 500). */
    val total: Int = 0,
    /** Son başarılı yükleme zamanı; null = hiç yüklenmedi. */
    val loadedAtMillis: Long? = null,
    val isLoading: Boolean = false,
    val error: ApiError? = null,
)

/** FastAPI /hazards uç noktalarına erişim. */
interface HazardRepository {
    /** Ayarlar ekranı için ham adres; tanımlı değilse null. */
    val serverAddress: String?
    val serverStatus: StateFlow<ApiStatus>
    val hazards: StateFlow<HazardListState>

    /** GET /health ile sunucunun ayakta olduğunu kontrol eder. */
    suspend fun checkConnection(): ApiResult<ServerHealth>

    /** GET /hazards ile listeyi yeniler, [hazards] akışını günceller. Geçici hatada kısa süre içinde 2 kez daha dener. */
    suspend fun refresh(): ApiResult<List<Hazard>>

    /** GET /hazards/nearby. */
    suspend fun nearby(center: GeoPoint, radiusMeters: Double): ApiResult<List<NearbyHazard>>

    /** GET /route/snap: en yakın yol üzerindeki nokta ve uzaklığı (metre). */
    suspend fun snapToRoad(point: GeoPoint): ApiResult<Pair<GeoPoint, Double>>

    /** POST /hazards. Başarılıysa sunucunun kaydettiği hali döner. */
    suspend fun create(hazard: NewHazard): ApiResult<Hazard>
}
