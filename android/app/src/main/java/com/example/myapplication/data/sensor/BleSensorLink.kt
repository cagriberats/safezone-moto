package com.example.myapplication.data.sensor

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import com.example.myapplication.data.system.PermissionStatusProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * GERÇEK: Telefonun Bluetooth LE'si ile ESP32'ye bağlanır.
 * Adımlar: tara (servis UUID / cihaz adı) → bağlan → servisleri bul → bilgi JSON'unu oku →
 * notify'ı aç → paketleri akıt. Bağlantı koparsa hata atar; yeniden deneme repository'nin işidir.
 *
 * Emülatörde Bluetooth sanaldır (gerçek ESP32 görünmez); bu sınıf fiziksel telefon içindir.
 */
@SuppressLint("MissingPermission") // İzinler run() başında kontrol edilir.
class BleSensorLink(
    private val context: Context,
    private val permissions: PermissionStatusProvider,
) : SensorLink {

    override suspend fun run(events: SensorLinkEvents) {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            ?: linkError(SensorLinkError.BluetoothUnavailable)
        val needsLocation = Build.VERSION.SDK_INT < Build.VERSION_CODES.S
        if (!permissions.hasBluetoothPermission() || (needsLocation && !permissions.hasLocationPermission())) {
            linkError(SensorLinkError.NoPermission)
        }
        if (!adapter.isEnabled) linkError(SensorLinkError.BluetoothOff)

        events.onPhase(LinkPhase.SCANNING, null)
        val found = scan(adapter)
        val name = found.scanRecord?.deviceName ?: ImuProtocol.DEVICE_NAME
        val uuids = found.scanRecord?.serviceUuids.orEmpty().map { it.uuid }
        if (ImuProtocol.LEGACY_SERVICE_UUID in uuids && ImuProtocol.SERVICE_UUID !in uuids) {
            linkError(SensorLinkError.LegacyFirmware)
        }

        events.onPhase(LinkPhase.CONNECTING, name)
        val session = GattSession(found.device)
        try {
            session.open(context)
            session.stream(events, name)
        } finally {
            session.close()
        }
    }

    private suspend fun scan(adapter: BluetoothAdapter): ScanResult {
        val scanner = adapter.bluetoothLeScanner ?: linkError(SensorLinkError.BluetoothOff)
        val filters = listOf(
            ScanFilter.Builder().setServiceUuid(ParcelUuid(ImuProtocol.SERVICE_UUID)).build(),
            // Eski sketch'i de bul ki "eski firmware" diye net uyarı verebilelim.
            ScanFilter.Builder().setServiceUuid(ParcelUuid(ImuProtocol.LEGACY_SERVICE_UUID)).build(),
            ScanFilter.Builder().setDeviceName(ImuProtocol.DEVICE_NAME).build(),
        )
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        return withTimeoutOrNull(SCAN_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                val callback = object : ScanCallback() {
                    override fun onScanResult(callbackType: Int, result: ScanResult) {
                        if (cont.isActive) {
                            runCatching { scanner.stopScan(this) }
                            cont.resume(result)
                        }
                    }

                    override fun onScanFailed(errorCode: Int) {
                        Log.w(TAG, "BLE tarama hatası: $errorCode")
                        if (cont.isActive) cont.resume(null)
                    }
                }
                scanner.startScan(filters, settings, callback)
                cont.invokeOnCancellation { runCatching { scanner.stopScan(callback) } }
            }
        } ?: linkError(SensorLinkError.DeviceNotFound)
    }

    /** Tek bir GATT bağlantısı. Android GATT işlemleri sırayla yapılmalı: her adım bir önceki bitince. */
    private class GattSession(private val device: BluetoothDevice) : BluetoothGattCallback() {
        private var gatt: BluetoothGatt? = null
        private val connected = CompletableDeferred<Unit>()
        private val servicesDiscovered = CompletableDeferred<Int>()
        private var pendingRead: CompletableDeferred<Pair<Int, ByteArray>>? = null
        private var pendingDescriptorWrite: CompletableDeferred<Int>? = null
        private val packets = Channel<Pair<ByteArray, Long>>(capacity = 256, onBufferOverflow = BufferOverflow.DROP_OLDEST)

        suspend fun open(context: Context) {
            gatt = device.connectGatt(context, false, this, BluetoothDevice.TRANSPORT_LE)
                ?: linkError(SensorLinkError.ConnectFailed(-1))
            withTimeoutOrNull(CONNECT_TIMEOUT_MS) { connected.await() }
                ?: linkError(SensorLinkError.ConnectFailed(-2), "bağlantı zaman aşımı")
        }

        suspend fun stream(events: SensorLinkEvents, name: String) {
            val g = gatt ?: linkError(SensorLinkError.ConnectionLost)
            if (!g.discoverServices()) linkError(SensorLinkError.ConnectFailed(-3))
            withTimeout(STEP_TIMEOUT_MS) { servicesDiscovered.await() }
                .let { if (it != BluetoothGatt.GATT_SUCCESS) linkError(SensorLinkError.ConnectFailed(it)) }

            val service = g.getService(ImuProtocol.SERVICE_UUID) ?: run {
                if (g.getService(ImuProtocol.LEGACY_SERVICE_UUID) != null) linkError(SensorLinkError.LegacyFirmware)
                linkError(SensorLinkError.MissingService)
            }
            val infoChar = service.getCharacteristic(ImuProtocol.INFO_CHAR_UUID) ?: linkError(SensorLinkError.MissingService)
            val imuChar = service.getCharacteristic(ImuProtocol.IMU_CHAR_UUID) ?: linkError(SensorLinkError.MissingService)

            val info = readInfo(g, infoChar)
            events.onInfo(info)
            validateInfo(info)

            enableNotifications(g, imuChar)
            // Daha kısa bağlantı aralığı: 20 Hz paketlerin gecikmesini azaltır (pil tüketimi artar).
            g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
            events.onPhase(LinkPhase.CONNECTED, name)

            while (true) {
                val (bytes, at) = withTimeoutOrNull(NO_DATA_TIMEOUT_MS) { packets.receive() }
                    ?: linkError(SensorLinkError.NoData)
                events.onPacket(bytes, at)
            }
        }

        private suspend fun readInfo(g: BluetoothGatt, c: BluetoothGattCharacteristic): ImuDeviceInfo {
            val deferred = CompletableDeferred<Pair<Int, ByteArray>>().also { pendingRead = it }
            if (!g.readCharacteristic(c)) linkError(SensorLinkError.InfoUnreadable, "okuma başlatılamadı")
            val (status, value) = withTimeout(STEP_TIMEOUT_MS) { deferred.await() }
            if (status != BluetoothGatt.GATT_SUCCESS) linkError(SensorLinkError.InfoUnreadable, "status=$status")
            return ImuProtocol.parseInfo(value.toString(Charsets.UTF_8))
                ?: linkError(SensorLinkError.InfoUnreadable, value.toString(Charsets.UTF_8))
        }

        @Suppress("DEPRECATION")
        private suspend fun enableNotifications(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (!g.setCharacteristicNotification(c, true)) linkError(SensorLinkError.ConnectFailed(-4))
            val cccd = c.getDescriptor(ImuProtocol.CCCD_UUID) ?: linkError(SensorLinkError.MissingService)
            val deferred = CompletableDeferred<Int>().also { pendingDescriptorWrite = it }
            val value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            val started = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeDescriptor(cccd, value) == BluetoothGatt.GATT_SUCCESS
            } else {
                cccd.value = value
                g.writeDescriptor(cccd)
            }
            if (!started) linkError(SensorLinkError.ConnectFailed(-5))
            val status = withTimeout(STEP_TIMEOUT_MS) { deferred.await() }
            if (status != BluetoothGatt.GATT_SUCCESS) linkError(SensorLinkError.ConnectFailed(status))
        }

        fun close() {
            gatt?.let {
                runCatching { it.disconnect() }
                runCatching { it.close() }
            }
            gatt = null
            packets.close()
        }

        // ---- Android geri çağrıları (Binder iş parçacığında gelir) ----

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                connected.complete(Unit)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                Log.i(TAG, "GATT bağlantısı kapandı (status=$status)")
                val error = SensorLinkException(
                    if (connected.isCompleted) SensorLinkError.ConnectionLost else SensorLinkError.ConnectFailed(status),
                )
                connected.completeExceptionally(error)
                servicesDiscovered.completeExceptionally(error)
                pendingRead?.completeExceptionally(error)
                pendingDescriptorWrite?.completeExceptionally(error)
                packets.close(error)
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            servicesDiscovered.complete(status)
        }

        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            pendingRead?.complete(status to value)
        }

        @Deprecated("Android 12 ve altı için")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            pendingRead?.complete(status to (c.value ?: ByteArray(0)))
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            pendingDescriptorWrite?.complete(status)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            if (c.uuid == ImuProtocol.IMU_CHAR_UUID) packets.trySend(value.copyOf() to System.currentTimeMillis())
        }

        @Deprecated("Android 12 ve altı için")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            val value = c.value ?: return
            if (c.uuid == ImuProtocol.IMU_CHAR_UUID) packets.trySend(value.copyOf() to System.currentTimeMillis())
        }
    }

    private companion object {
        const val TAG = "SafeZoneBle"
        const val SCAN_TIMEOUT_MS = 15_000L
        const val CONNECT_TIMEOUT_MS = 10_000L
        const val STEP_TIMEOUT_MS = 8_000L
    }
}
