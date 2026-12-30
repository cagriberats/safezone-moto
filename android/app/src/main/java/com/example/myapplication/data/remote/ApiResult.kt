package com.example.myapplication.data.remote

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.SerializationException
import retrofit2.HttpException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.net.UnknownServiceException

/** Bir API çağrısının sonucu: ya değer ya da kullanıcıya gösterilebilir hata. */
sealed interface ApiResult<out T> {
    data class Success<T>(val value: T) : ApiResult<T>
    data class Failure(val error: ApiError) : ApiResult<Nothing>
}

/** Kullanıcıya anlaşılır mesaj gösterebilmek için hata türleri. */
sealed interface ApiError {
    /** local.properties içinde safezone.apiBaseUrl yok veya geçersiz. */
    data object NotConfigured : ApiError

    /** Sunucu belirtilen sürede yanıt vermedi. */
    data object Timeout : ApiError

    /** Sunucuya hiç ulaşılamadı (kapalı, yanlış IP/port, ağ yok). */
    data object Unreachable : ApiError

    /** Android şifresiz HTTP'yi engelledi (release derleme veya ağ güvenlik ayarı). */
    data object CleartextBlocked : ApiError

    /** Sunucu yanıt verdi ama hata koduyla (422 = geçersiz veri, 500 = sunucu hatası…). */
    data class Http(val code: Int) : ApiError

    /** Yanıt beklenen JSON biçiminde değil (model uyumsuzluğu). */
    data object InvalidResponse : ApiError

    data object Unexpected : ApiError
}

private const val TAG = "SafeZoneApi"

/** Kısa süre sonra kendiliğinden düzelebilecek hatalar (tekrar denemeye değer). */
internal fun ApiError.isTransient(): Boolean = when (this) {
    ApiError.Timeout, ApiError.Unreachable -> true
    is ApiError.Http -> code == 502 || code == 503 || code == 504
    else -> false
}

/**
 * Kontrollü tekrar deneme: sadece geçici hatalarda, en fazla [maxRetries] kez,
 * her seferinde bekleme iki katına çıkar (1 sn, 2 sn). Sınırsız istek atılmaz.
 * Sadece GET gibi tekrarı zararsız isteklerde kullanılır (POST'u tekrarlamak çift kayıt açabilir).
 */
internal suspend fun <T> apiCallWithRetry(
    name: String,
    maxRetries: Int = ApiConfig.MAX_RETRIES,
    baseDelayMs: Long = ApiConfig.RETRY_BASE_DELAY_MS,
    block: suspend () -> T,
): ApiResult<T> {
    var attempt = 0
    while (true) {
        val result = apiCall(if (attempt == 0) name else "$name (tekrar $attempt/$maxRetries)", block)
        if (result is ApiResult.Failure && result.error.isTransient() && attempt < maxRetries) {
            delay(baseDelayMs shl attempt)
            attempt++
            continue
        }
        return result
    }
}

/** Retrofit çağrısını çalıştırır, istisnaları ApiError'a çevirir ve logcat'e yazar. */
internal suspend fun <T> apiCall(name: String, block: suspend () -> T): ApiResult<T> = try {
    ApiResult.Success(block()).also { Log.d(TAG, "$name: OK") }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    val error = e.toApiError()
    val body = (e as? HttpException)?.response()?.errorBody()?.string()?.take(500)
    Log.w(TAG, "$name: $error ${e.javaClass.simpleName}: ${e.message} ${body.orEmpty()}")
    ApiResult.Failure(error)
}

internal fun Throwable.toApiError(): ApiError = when (this) {
    is HttpException -> ApiError.Http(code())
    is SerializationException, is IllegalArgumentException -> ApiError.InvalidResponse
    // OkHttp, izin verilmeyen HTTP isteğinde "CLEARTEXT communication ... not permitted" fırlatır.
    is UnknownServiceException -> if (message?.contains("CLEARTEXT", ignoreCase = true) == true) {
        ApiError.CleartextBlocked
    } else {
        ApiError.Unexpected
    }
    is InterruptedIOException -> ApiError.Timeout // SocketTimeoutException dahil
    is ConnectException, is NoRouteToHostException, is UnknownHostException -> ApiError.Unreachable
    is IOException -> ApiError.Unreachable // bağlantı yarıda koptu vb.
    else -> ApiError.Unexpected
}
