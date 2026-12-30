    package com.example.myapplication.data.ride

import com.example.myapplication.data.model.GeoPoint
import com.example.myapplication.data.model.HazardSource
import com.example.myapplication.data.model.HazardType
import com.example.myapplication.data.model.NewHazard
import com.example.myapplication.data.remote.ApiError
import com.example.myapplication.data.remote.ApiResult
import com.example.myapplication.data.voice.VoiceCommandListener
import com.example.myapplication.data.voice.VoiceStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** "Bildir" denen yer. Türü sürüş bitince sorulur; o zamana kadar sadece telefonda durur. */
@Serializable
data class RideMark(
    val id: Long,
    val latitude: Double,
    val longitude: Double,
    val speedKmh: Double?,
    val atMillis: Long,
) {
    val location get() = GeoPoint(latitude, longitude)
}

/** Son komutun sonucu (ekranda kısa süre gösterilir). */
sealed interface MarkEvent {
    val atMillis: Long

    data class Placed(val count: Int, override val atMillis: Long) : MarkEvent
    data class NoLocation(override val atMillis: Long) : MarkEvent
    data class OutsideRegion(override val atMillis: Long) : MarkEvent
}

data class RideMarksState(
    val riding: Boolean = false,
    /** Türü henüz sorulmamış işaretler, eskiden yeniye. */
    val marks: List<RideMark> = emptyList(),
    val lastEvent: MarkEvent? = null,
    val sending: Boolean = false,
    val error: ApiError? = null,
    /** Sunucuya ulaşılamadı, kullanıcı "Sonra" dedi: sonraki sürüş sonuna kadar sorulmaz. */
    val postponed: Boolean = false,
) {
    /** Sürüş bitti ve sorulacak işaret var. */
    val question: RideMark? get() = marks.firstOrNull()?.takeIf { !riding && !postponed }
}

/**
 * Sürüşte "bildir" komutunu dinler, söylendiği yere işaret koyar; sürüş bitince her işaretin
 * çukur mu diğer tehlike mi olduğu sorulur ve cevap sunucuya kaydedilir (source = user_report).
 * İşaretler [save] ile saklanır: uygulama kapanırsa kaybolmaz.
 */
class RideMarks(
    private val scope: CoroutineScope,
    private val voice: VoiceCommandListener,
    private val location: () -> GeoPoint?,
    private val speedKmh: () -> Float?,
    private val inRegion: (GeoPoint) -> Boolean,
    private val create: suspend (NewHazard) -> ApiResult<*>,
    saved: String?,
    private val save: (String) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow(RideMarksState(marks = decode(saved)))
    val state: StateFlow<RideMarksState> = _state
    val voiceStatus: StateFlow<VoiceStatus> = voice.status

    private var visible = true

    fun startRide() {
        _state.update { it.copy(riding = true, lastEvent = null, error = null, postponed = false) }
        updateListening()
    }

    fun stopRide() {
        _state.update { it.copy(riding = false, lastEvent = null) }
        updateListening()
    }

    /** Android arka plandaki uygulamaya mikrofon vermez: ekrana dönünce dinleme yeniden başlar. */
    fun setAppVisible(isVisible: Boolean) {
        if (visible == isVisible) return
        visible = isVisible
        updateListening()
    }

    private fun updateListening() {
        if (_state.value.riding && visible) voice.start(::onCommand) else voice.stop()
    }

    internal fun onCommand() {
        if (!_state.value.riding) return
        val at = now()
        val point = location()
        val event = when {
            point == null -> MarkEvent.NoLocation(at)
            !inRegion(point) -> MarkEvent.OutsideRegion(at)
            else -> null
        }
        if (event != null || point == null) {
            _state.update { it.copy(lastEvent = event) }
            return
        }
        _state.update {
            val id = maxOf(at, (it.marks.lastOrNull()?.id ?: 0) + 1)
            val marks = it.marks + RideMark(id, point.latitude, point.longitude, speedKmh()?.toDouble(), at)
            it.copy(marks = marks, lastEvent = MarkEvent.Placed(marks.size, at))
        }
        persist()
    }

    /** Sorulan işaretin türü. Kayıt başarısızsa işaret silinmez, soru hata ile ekranda kalır. */
    fun answer(mark: RideMark, type: HazardType) {
        val s = _state.value
        if (s.sending || s.question != mark) return
        _state.update { it.copy(sending = true, error = null) }
        scope.launch {
            val result = create(NewHazard(type, HazardSource.USER_REPORT, mark.location, mark.speedKmh))
            _state.update {
                when (result) {
                    is ApiResult.Success -> it.copy(sending = false, marks = it.marks - mark)
                    is ApiResult.Failure -> it.copy(sending = false, error = result.error)
                }
            }
            persist()
        }
    }

    /** Sunucuya ulaşılamıyorsa soruyu ertele; işaretler saklı kalır. */
    fun postpone() = _state.update { it.copy(postponed = true, error = null) }

    private fun persist() = save(Json.encodeToString(_state.value.marks))

    private companion object {
        fun decode(text: String?): List<RideMark> =
            text?.let { runCatching { Json.decodeFromString<List<RideMark>>(it) }.getOrNull() }.orEmpty()
    }
}
