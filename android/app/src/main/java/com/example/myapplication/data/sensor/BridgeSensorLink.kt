package com.example.myapplication.data.sensor

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

/**
 * GELİŞTİRME / TEST: Bilgisayardaki ble_bridge.py'ye TCP ile bağlanır.
 * Köprü, ESP32'den Bluetooth ile aldığı 20 baytlık paketleri DEĞİŞTİRMEDEN iletir; veri gerçektir,
 * sadece Bluetooth işini telefon yerine bilgisayar yapar. Ekranda kaynak "PC köprüsü" diye yazar.
 *
 * Çerçeve: [tip: u8][uzunluk: u16 LE][veri]
 *   1 = bilgi JSON'u (ESP32'den okunan), 2 = IMU paketi (20 bayt),
 *   3 = köprü durumu JSON {"esp32":"connected|searching|connecting","message":".."}, 4 = canlılık sinyali
 */
class BridgeSensorLink(private val host: String, private val port: Int) : SensorLink {

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun run(events: SensorLinkEvents) = withContext(Dispatchers.IO) {
        events.onPhase(LinkPhase.CONNECTING, null)
        val socket = Socket()
        // Bloklayan okuma iptal edilemez: iş iptal edilince soketi kapatarak okumayı bitir.
        val closer = currentCoroutineContext()[Job]?.invokeOnCompletion { runCatching { socket.close() } }
        try {
            try {
                socket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
            } catch (e: IOException) {
                linkError(SensorLinkError.BridgeUnreachable, e.message)
            }
            socket.soTimeout = NO_DATA_TIMEOUT_MS.toInt()
            val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
            var info: ImuDeviceInfo? = null
            var deviceConnected = false
            var lastStatusMessage: String? = null
            var lastPacketAt = System.currentTimeMillis()

            while (true) {
                ensureActive()
                val type: Int
                val payload: ByteArray
                try {
                    type = input.readUnsignedByte()
                    val len = input.readUnsignedByte() or (input.readUnsignedByte() shl 8)
                    payload = ByteArray(len).also { input.readFully(it) }
                } catch (e: SocketTimeoutException) {
                    linkError(SensorLinkError.NoData)
                } catch (e: IOException) {
                    ensureActive()
                    linkError(SensorLinkError.ConnectionLost, e.message)
                }

                when (type) {
                    TYPE_INFO -> {
                        val parsed = ImuProtocol.parseInfo(payload.toString(Charsets.UTF_8))
                            ?: linkError(SensorLinkError.InfoUnreadable)
                        events.onInfo(parsed)
                        validateInfo(parsed)
                        info = parsed
                    }

                    TYPE_PACKET -> if (info != null) {
                        if (!deviceConnected) {
                            deviceConnected = true
                            events.onPhase(LinkPhase.CONNECTED, "${ImuProtocol.DEVICE_NAME} (PC köprüsü)")
                        }
                        lastPacketAt = System.currentTimeMillis()
                        events.onPacket(payload, lastPacketAt)
                    }

                    TYPE_STATUS -> {
                        val obj = runCatching { json.parseToJsonElement(payload.toString(Charsets.UTF_8)) as JsonObject }.getOrNull()
                        val esp32 = obj?.get("esp32")?.jsonPrimitive?.content
                        lastStatusMessage = obj?.get("message")?.jsonPrimitive?.content
                        events.onNote(if (esp32 == "connected") null else lastStatusMessage)
                        if (esp32 != "connected") {
                            if (deviceConnected) linkError(SensorLinkError.ConnectionLost, lastStatusMessage)
                            info = null
                            events.onPhase(LinkPhase.SCANNING, null)
                        }
                    }

                    TYPE_HEARTBEAT -> {
                        // ESP32 beklenirken bağlantı açık kalır; köprünün mesajı onNote ile ekranda gösterilir.
                        if (deviceConnected && System.currentTimeMillis() - lastPacketAt > NO_DATA_TIMEOUT_MS) {
                            linkError(SensorLinkError.NoData)
                        }
                    }
                }
            }
        } finally {
            closer?.dispose()
            runCatching { socket.close() }
        }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 3_000
        const val TYPE_INFO = 1
        const val TYPE_PACKET = 2
        const val TYPE_STATUS = 3
        const val TYPE_HEARTBEAT = 4
    }
}
