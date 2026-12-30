package com.example.myapplication.data.sensor

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * ESP32 firmware'i (esp32/safezone_moto_ble) ile Android arasındaki BLE protokolü, sürüm 1.
 * Firmware'deki tanımlarla birebir aynı tutulmalı.
 */
object ImuProtocol {
    const val DEVICE_NAME = "SafeZone_Moto"
    val SERVICE_UUID: UUID = UUID.fromString("b7039a3c-a94b-4c75-8cfe-b67c1475c1cd")
    val IMU_CHAR_UUID: UUID = UUID.fromString("b6ad04ab-fa5f-43a4-8c67-6888ca3904bd")
    val INFO_CHAR_UUID: UUID = UUID.fromString("339c12c4-55a7-4af0-a57d-cc0ee5fb090d")

    /** Standart "Client Characteristic Configuration" tanımlayıcısı (notify açmak için). */
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    /** Eski sketch'in (sketch_dec6a) servis UUID'si: bulunursa "eski firmware" uyarısı verilir. */
    val LEGACY_SERVICE_UUID: UUID = UUID.fromString("12345678-1234-1234-1234-123456789abc")

    const val VERSION = 1
    const val PACKET_SIZE = 20

    private val json = Json { ignoreUnknownKeys = true }

    /** 20 baytlık notify paketini çözer. Boyut/sürüm uymazsa null (paket atılır, sahte değer üretilmez). */
    fun parsePacket(bytes: ByteArray): ImuRawPacket? {
        if (bytes.size != PACKET_SIZE) return null
        if (bytes[0].toInt() and 0xFF != VERSION) return null
        fun u8(i: Int) = bytes[i].toInt() and 0xFF
        fun u16(i: Int) = u8(i) or (u8(i + 1) shl 8)
        fun s16(i: Int) = u16(i).toShort().toInt()
        val time = u8(4).toLong() or (u8(5).toLong() shl 8) or (u8(6).toLong() shl 16) or (u8(7).toLong() shl 24)
        return ImuRawPacket(
            readErrorFlag = u8(1) and 0x01 != 0,
            seq = u16(2),
            deviceTimeMs = time,
            ax = s16(8), ay = s16(10), az = s16(12),
            gx = s16(14), gy = s16(16), gz = s16(18),
        )
    }

    /** Bilgi karakteristiğindeki JSON. Çözülemezse veya ölçekler mantıksızsa null. */
    fun parseInfo(text: String): ImuDeviceInfo? = runCatching {
        json.decodeFromString(ImuDeviceInfoDto.serializer(), text).let {
            ImuDeviceInfo(it.firmware, it.protocol, it.rateHz, it.accelLsbPerG, it.gyroLsbPerDps, it.mpuOk)
        }
    }.getOrNull()?.takeIf { it.accelLsbPerG > 0 && it.gyroLsbPerDps > 0 && it.rateHz > 0 }
}

@Serializable
private data class ImuDeviceInfoDto(
    @SerialName("fw") val firmware: String,
    @SerialName("proto") val protocol: Int,
    @SerialName("rate_hz") val rateHz: Int,
    @SerialName("accel_lsb_per_g") val accelLsbPerG: Double,
    @SerialName("gyro_lsb_per_dps") val gyroLsbPerDps: Double,
    @SerialName("mpu_ok") val mpuOk: Boolean,
)

/** ESP32'nin bildirdiği ayarlar; ham sayımlar bu ölçeklerle fiziksel birime çevrilir. */
data class ImuDeviceInfo(
    val firmware: String,
    val protocol: Int,
    val rateHz: Int,
    val accelLsbPerG: Double,
    val gyroLsbPerDps: Double,
    val mpuOk: Boolean,
)

/** Kablosuz gelen ham paket (MPU6050 sayımları). */
data class ImuRawPacket(
    val readErrorFlag: Boolean,
    val seq: Int,
    val deviceTimeMs: Long,
    val ax: Int, val ay: Int, val az: Int,
    val gx: Int, val gy: Int, val gz: Int,
) {
    fun toSample(info: ImuDeviceInfo, receivedAtMillis: Long) = ImuSample(
        seq = seq,
        deviceTimeMs = deviceTimeMs,
        receivedAtMillis = receivedAtMillis,
        axG = ax / info.accelLsbPerG, ayG = ay / info.accelLsbPerG, azG = az / info.accelLsbPerG,
        gxDps = gx / info.gyroLsbPerDps, gyDps = gy / info.gyroLsbPerDps, gzDps = gz / info.gyroLsbPerDps,
    )
}

/**
 * Bir MPU6050 ölçümü, sensörün KENDİ eksenlerinde ve fiziksel birimde.
 * İvme: g (durgunken yukarı bakan eksen +1 g okur). Açısal hız: derece/sn.
 */
data class ImuSample(
    val seq: Int,
    val deviceTimeMs: Long,
    val receivedAtMillis: Long,
    val axG: Double, val ayG: Double, val azG: Double,
    val gxDps: Double, val gyDps: Double, val gzDps: Double,
) {
    val accelMagnitudeG: Double get() = kotlin.math.sqrt(axG * axG + ayG * ayG + azG * azG)
    val gyroMagnitudeDps: Double get() = kotlin.math.sqrt(gxDps * gxDps + gyDps * gyDps + gzDps * gzDps)
}

/**
 * Sıra numarasından kayıp paket sayar (16 bit, 65535'ten sonra 0'a döner).
 * Çok büyük sıçrama (ESP32 yeniden başladı) kayıp sayılmaz, sayaç yeniden hizalanır.
 */
class PacketLossTracker {
    var received: Long = 0; private set
    var lost: Long = 0; private set
    private var lastSeq: Int? = null

    /** @return bu paketten önce kaybolan paket sayısı. */
    fun onPacket(seq: Int): Int {
        received++
        val prev = lastSeq
        lastSeq = seq
        if (prev == null) return 0
        val gap = (seq - prev - 1 + 65536) % 65536
        return if (gap in 1..MAX_COUNTED_GAP) gap.also { lost += it } else 0
    }

    fun reset() {
        received = 0; lost = 0; lastSeq = null
    }

    private companion object {
        /** 20 Hz'de ~10 sn. Daha büyük boşluk = yeniden başlama/yeniden bağlanma. */
        const val MAX_COUNTED_GAP = 200
    }
}
