package com.example.myapplication.data.repository

import android.util.Log
import com.example.myapplication.data.model.ConnectionStatus
import com.example.myapplication.data.sensor.ImuDeviceInfo
import com.example.myapplication.data.sensor.ImuProtocol
import com.example.myapplication.data.sensor.ImuSample
import com.example.myapplication.data.sensor.LinkPhase
import com.example.myapplication.data.sensor.PacketLossTracker
import com.example.myapplication.data.sensor.SensorLink
import com.example.myapplication.data.sensor.SensorLinkError
import com.example.myapplication.data.sensor.SensorLinkEvents
import com.example.myapplication.data.sensor.SensorLinkException
import com.example.myapplication.data.sensor.SensorSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * GERÇEK: Seçilen kaynaktan (BLE ya da PC köprüsü) ESP32 verisini alır.
 * Bağlantı koparsa artan aralıklarla (2→4→8→15 sn) yeniden dener; kalıcı hatalarda (izin yok,
 * eski firmware, Bluetooth yok) durur ve kullanıcıdan işlem bekler. Sahte veri üretmez.
 */
class LiveSensorRepository(
    private val scope: CoroutineScope,
    private val links: Map<SensorSource, SensorLink>,
    override val defaultSource: SensorSource,
    private val now: () -> Long = System::currentTimeMillis,
) : SensorRepository {

    private val _stream = MutableStateFlow(SensorStreamState())
    override val stream: StateFlow<SensorStreamState> = _stream

    private val _samples = MutableSharedFlow<ImuSample>(extraBufferCapacity = 256, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val samples: SharedFlow<ImuSample> = _samples

    override val availableSources: List<SensorSource> = SensorSource.entries.filter { it in links }

    override val status: StateFlow<ConnectionStatus> = _stream
        .map { it.toConnectionStatus() }
        .stateIn(scope, SharingStarted.Eagerly, ConnectionStatus.DISCONNECTED)

    override val deviceName: StateFlow<String?> = _stream
        .map { if (it.phase == LinkPhase.CONNECTED) it.deviceName else null }
        .stateIn(scope, SharingStarted.Eagerly, null)

    private var job: Job? = null
    private val tracker = PacketLossTracker()
    private val arrivals = ArrayDeque<Long>()

    override fun connect(source: SensorSource) {
        val link = links[source] ?: return
        job?.cancel()
        tracker.reset()
        arrivals.clear()
        _stream.value = SensorStreamState(active = true, source = source)
        job = scope.launch { runWithRetry(link) }
    }

    override fun disconnect() {
        job?.cancel()
        job = null
        _stream.value = SensorStreamState()
    }

    private suspend fun runWithRetry(link: SensorLink) {
        var failures = 0
        while (scope.isActive) {
            var info: ImuDeviceInfo? = null
            var gotData = false
            try {
                link.run(object : SensorLinkEvents {
                    override fun onPhase(phase: LinkPhase, deviceName: String?) {
                        _stream.update {
                            it.copy(
                                phase = phase, deviceName = deviceName ?: it.deviceName, error = null, retryInSeconds = null,
                                note = if (phase == LinkPhase.CONNECTED) null else it.note,
                            )
                        }
                    }

                    override fun onInfo(info2: ImuDeviceInfo) {
                        info = info2
                        _stream.update { it.copy(info = info2) }
                    }

                    override fun onNote(text: String?) {
                        _stream.update { it.copy(note = text) }
                    }

                    override fun onPacket(bytes: ByteArray, receivedAtMillis: Long) {
                        val i = info ?: return
                        val packet = ImuProtocol.parsePacket(bytes) ?: return
                        gotData = true
                        tracker.onPacket(packet.seq)
                        val sample = packet.toSample(i, receivedAtMillis)
                        _samples.tryEmit(sample)
                        _stream.update {
                            it.copy(latest = sample, rateHz = rate(receivedAtMillis), received = tracker.received, lost = tracker.lost)
                        }
                    }
                })
            } catch (e: CancellationException) {
                throw e
            } catch (e: SensorLinkException) {
                Log.w(TAG, "Sensör bağlantısı: ${e.error} ${e.message}")
                if (gotData) failures = 0
                failures++
                if (e.error.isPermanent) {
                    _stream.update { it.copy(phase = null, error = e.error, retryInSeconds = null, rateHz = null) }
                    return
                }
                val waitS = retryDelaySeconds(failures)
                _stream.update { it.copy(phase = null, error = e.error, rateHz = null) }
                for (left in waitS downTo 1) {
                    _stream.update { it.copy(retryInSeconds = left) }
                    delay(1_000)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Beklenmeyen sensör hatası", e)
                _stream.update { it.copy(phase = null, error = SensorLinkError.ConnectionLost, rateHz = null) }
                delay(5_000)
            }
        }
    }

    private fun rate(at: Long): Double? {
        arrivals.addLast(at)
        while (arrivals.isNotEmpty() && at - arrivals.first() > RATE_WINDOW_MS) arrivals.removeFirst()
        if (arrivals.size < 2) return null
        val span = (arrivals.last() - arrivals.first()).coerceAtLeast(1)
        return (arrivals.size - 1) * 1000.0 / span
    }

    private fun SensorStreamState.toConnectionStatus(): ConnectionStatus = when {
        !active -> ConnectionStatus.DISCONNECTED
        error == SensorLinkError.NoPermission -> ConnectionStatus.NO_PERMISSION
        phase == LinkPhase.CONNECTED && latest != null && now() - latest.receivedAtMillis < 3_000 -> ConnectionStatus.CONNECTED
        error != null && error.isPermanent -> ConnectionStatus.DISCONNECTED
        else -> ConnectionStatus.SEARCHING
    }

    companion object {
        private const val TAG = "SafeZoneSensor"
        private const val RATE_WINDOW_MS = 2_000L

        internal fun retryDelaySeconds(failures: Int): Int = when (failures) {
            0, 1 -> 2
            2 -> 4
            3 -> 8
            else -> 15
        }
    }
}
