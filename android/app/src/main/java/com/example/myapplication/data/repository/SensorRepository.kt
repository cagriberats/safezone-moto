package com.example.myapplication.data.repository

import com.example.myapplication.data.model.ConnectionStatus
import com.example.myapplication.data.sensor.ImuDeviceInfo
import com.example.myapplication.data.sensor.ImuSample
import com.example.myapplication.data.sensor.LinkPhase
import com.example.myapplication.data.sensor.SensorLinkError
import com.example.myapplication.data.sensor.SensorSource
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/** Sensör bağlantısının ekranda gösterilen anlık durumu. */
data class SensorStreamState(
    /** Kullanıcı bağlanmayı başlattı mı (bağlantı kurulmamış olsa da). */
    val active: Boolean = false,
    val source: SensorSource? = null,
    val phase: LinkPhase? = null,
    val deviceName: String? = null,
    val info: ImuDeviceInfo? = null,
    val latest: ImuSample? = null,
    /** Son ~2 sn'de ölçülen paket hızı (Hz). */
    val rateHz: Double? = null,
    val received: Long = 0,
    val lost: Long = 0,
    val error: SensorLinkError? = null,
    /** Kaynaktan gelen açıklama (PC köprüsünün durumu gibi). */
    val note: String? = null,
    /** Hata sonrası otomatik yeniden denemeye kalan süre; null = deneme yok. */
    val retryInSeconds: Int? = null,
)

/** ESP32 + MPU6050 sensör verisi (BLE ya da geliştirme için PC köprüsü). */
interface SensorRepository {
    val status: StateFlow<ConnectionStatus>

    /** Bağlı cihazın adı; yoksa null. */
    val deviceName: StateFlow<String?>

    val stream: StateFlow<SensorStreamState>

    /** Her geçerli ölçüm (sensör eksenleri, fiziksel birim). Sadece gerçek paketlerden üretilir. */
    val samples: SharedFlow<ImuSample>

    /** Kullanılabilir kaynaklar (PC köprüsü sadece debug derlemede). */
    val availableSources: List<SensorSource>

    /** Tercih edilen kaynak (emülatörde köprü, telefonda Bluetooth). */
    val defaultSource: SensorSource

    fun connect(source: SensorSource)
    fun disconnect()
}
