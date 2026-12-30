package com.example.myapplication.data.remote

import android.os.Build
import com.example.myapplication.BuildConfig
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * FastAPI adresinin uygulamadaki TEK kaynağı.
 * Değerler derleme sırasında local.properties'ten gelir (app/build.gradle.kts):
 *   safezone.apiBaseUrl.emulator  → Android emülatörü. 10.0.2.2 emülatörde "bu bilgisayar" demektir.
 *   safezone.apiBaseUrl.device    → Fiziksel telefon. Aynı Wi-Fi'daki bilgisayarın yerel IP'si.
 *
 * 127.0.0.1 / localhost cihazın KENDİSİDİR (bilgisayar değil), bu yüzden kullanılmaz.
 */
object ApiConfig {
    enum class Target { EMULATOR, DEVICE }

    /** Uygulama şu an nerede çalışıyor? */
    val target: Target = if (isProbablyEmulator()) Target.EMULATOR else Target.DEVICE

    /** Ayarlar ekranında gösterilecek ham değer (boşsa null). */
    val rawBaseUrl: String? = when (target) {
        Target.EMULATOR -> BuildConfig.API_BASE_URL_EMULATOR
        Target.DEVICE -> BuildConfig.API_BASE_URL_DEVICE
    }.takeIf { it.isNotBlank() }

    /** Geçerli adres; tanımlı değil veya hatalıysa null (o zaman hiç istek atılmaz). */
    val baseUrl: HttpUrl? = rawBaseUrl?.let(::parseBaseUrl)

    const val CONNECT_TIMEOUT_SECONDS = 5L
    const val READ_TIMEOUT_SECONDS = 10L

    /** Geçici hatada (zaman aşımı, bağlantı reddi, 502/503/504) GET isteklerini en fazla bu kadar tekrar dene. */
    const val MAX_RETRIES = 2
    const val RETRY_BASE_DELAY_MS = 1_000L

    /** Retrofit adresin "/" ile bitmesini ister; eksikse eklenir. */
    internal fun parseBaseUrl(raw: String): HttpUrl? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val withSlash = if (trimmed.endsWith("/")) trimmed else "$trimmed/"
        return withSlash.toHttpUrlOrNull()
    }

    /** Android Studio emülatörü (goldfish/ranchu) için bilinen işaretler. */
    private fun isProbablyEmulator(): Boolean {
        // Build alanları bazı ortamlarda (JVM birim testi) null olabilir.
        val hardware = Build.HARDWARE.orEmpty()
        val fingerprint = Build.FINGERPRINT.orEmpty()
        return hardware == "ranchu" || hardware == "goldfish" ||
            fingerprint.startsWith("generic") || fingerprint.contains("emulator") ||
            Build.PRODUCT.orEmpty().contains("sdk_gphone") || Build.MODEL.orEmpty().contains("Android SDK built for")
    }
}
