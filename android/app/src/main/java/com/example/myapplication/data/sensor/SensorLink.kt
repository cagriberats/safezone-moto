package com.example.myapplication.data.sensor

/** Sensör verisinin telefona hangi yoldan geldiği. İkisi de GERÇEK ESP32 verisidir. */
enum class SensorSource {
    /** Telefonun kendi Bluetooth LE'si ile ESP32'ye doğrudan bağlantı (asıl kullanım). */
    BLUETOOTH,

    /**
     * Geliştirme: bilgisayar ESP32'ye kendi Bluetooth'u ile bağlanır (ble_bridge.py), paketleri
     * değiştirmeden TCP ile uygulamaya iletir. Emülatörde gerçek BLE olmadığı için test yolu.
     */
    PC_BRIDGE,
}

enum class LinkPhase { SCANNING, CONNECTING, CONNECTED }

/** Bağlantı hatası. [isPermanent]: kullanıcı bir şey yapmadan tekrar denemek anlamsız. */
sealed interface SensorLinkError {
    val isPermanent: Boolean get() = false

    data object BluetoothUnavailable : SensorLinkError { override val isPermanent = true }
    data object NoPermission : SensorLinkError { override val isPermanent = true }
    data object BluetoothOff : SensorLinkError
    data object DeviceNotFound : SensorLinkError
    data class ConnectFailed(val code: Int) : SensorLinkError
    /** Bulunan cihazda eski sketch (sketch_dec6a) çalışıyor: yeni firmware yüklenmeli. */
    data object LegacyFirmware : SensorLinkError { override val isPermanent = true }
    data object MissingService : SensorLinkError { override val isPermanent = true }
    data object InfoUnreadable : SensorLinkError
    data object UnsupportedProtocol : SensorLinkError { override val isPermanent = true }
    /** ESP32 çalışıyor ama MPU6050 okunamıyor (kablo/sensör). */
    data object MpuNotReady : SensorLinkError
    data object ConnectionLost : SensorLinkError
    /** Bağlı ama birkaç saniyedir paket gelmiyor. */
    data object NoData : SensorLinkError
    data object BridgeUnreachable : SensorLinkError
    /** Köprü çalışıyor ama ESP32'ye bağlı değil. [detail]: köprünün mesajı. */
    data class BridgeWaitingForDevice(val detail: String?) : SensorLinkError
}

class SensorLinkException(val error: SensorLinkError, message: String? = null) :
    Exception(message ?: error.toString())

interface SensorLinkEvents {
    fun onPhase(phase: LinkPhase, deviceName: String?)
    fun onInfo(info: ImuDeviceInfo)
    fun onPacket(bytes: ByteArray, receivedAtMillis: Long)

    /** Kaynağın kullanıcıya açıklaması (ör. köprünün "ESP32 bulunamadı…" mesajı); null = temizle. */
    fun onNote(text: String?) {}
}

/** Bir bağlantı denemesi. Hata olursa [SensorLinkException] atar; iptal edilene kadar veri akıtır. */
interface SensorLink {
    suspend fun run(events: SensorLinkEvents)
}

internal fun linkError(error: SensorLinkError, message: String? = null): Nothing =
    throw SensorLinkException(error, message)

/** Bağlantıda paket beklenen en uzun süre; aşılırsa [SensorLinkError.NoData]. */
internal const val NO_DATA_TIMEOUT_MS = 3_000L

/** Ortak bilgi doğrulaması: sürüm ve sensör durumu. */
internal fun validateInfo(info: ImuDeviceInfo) {
    if (info.protocol != ImuProtocol.VERSION) linkError(SensorLinkError.UnsupportedProtocol, "proto=${info.protocol}")
    if (!info.mpuOk) linkError(SensorLinkError.MpuNotReady)
}
