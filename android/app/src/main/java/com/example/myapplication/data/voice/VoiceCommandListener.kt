package com.example.myapplication.data.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import com.example.myapplication.data.system.PermissionStatusProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class VoiceStatus {
    OFF,
    STARTING,

    /** Mikrofon açık, komut bekleniyor. */
    LISTENING,
    NO_PERMISSION,

    /** Cihazda ses tanıma servisi yok. */
    UNAVAILABLE,

    /** Servis Türkçe tanımıyor (dil paketi yok). */
    NO_TURKISH,

    /** Tanıma sunucusuna ulaşılamıyor; aralıklarla yeniden denenir. */
    NETWORK_ERROR,
}

/** "bildir" komutunu dinleyen kaynak. */
interface VoiceCommandListener {
    val status: StateFlow<VoiceStatus>

    fun start(onCommand: () -> Unit)
    fun stop()
}

/**
 * Android'in ses tanıma servisiyle dinler. Servis her cümleden ya da sessizlikten sonra kendini
 * kapattığı için oturum hemen yeniden açılır; iki oturum arasında çok kısa bir boşluk olabilir.
 * Ses, cihazdaki servise göre internet üzerinden Google'da tanınabilir.
 * SpeechRecognizer yalnızca ana iş parçacığında kullanılabilir.
 */
class AndroidVoiceCommandListener(
    private val context: Context,
    private val permissions: PermissionStatusProvider,
) : VoiceCommandListener {
    private val _status = MutableStateFlow(VoiceStatus.OFF)
    override val status: StateFlow<VoiceStatus> = _status

    private val main = Handler(Looper.getMainLooper())
    private val counter = CommandCounter()
    private var recognizer: SpeechRecognizer? = null
    private var onCommand: (() -> Unit)? = null
    private val listen = Runnable { listenNow() }

    override fun start(onCommand: () -> Unit) {
        main.post {
            this.onCommand = onCommand
            schedule(0)
        }
    }

    override fun stop() {
        main.post {
            onCommand = null
            main.removeCallbacks(listen)
            release()
            _status.value = VoiceStatus.OFF
        }
    }

    private fun schedule(delayMs: Long) {
        main.removeCallbacks(listen)
        if (onCommand != null) main.postDelayed(listen, delayMs)
    }

    private fun release() {
        recognizer?.destroy()
        recognizer = null
    }

    private fun listenNow() {
        if (onCommand == null) return
        if (!permissions.hasMicrophonePermission()) {
            _status.value = VoiceStatus.NO_PERMISSION
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            _status.value = VoiceStatus.UNAVAILABLE
            return
        }
        if (_status.value == VoiceStatus.OFF || _status.value == VoiceStatus.NO_PERMISSION) {
            _status.value = VoiceStatus.STARTING
        }
        counter.newSession()
        val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(context).also {
            it.setRecognitionListener(Listener())
            recognizer = it
        }
        r.startListening(INTENT)
    }

    private fun onTexts(bundle: Bundle?) {
        val texts = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return
        val command = onCommand ?: return
        repeat(counter.onText(texts)) {
            Log.i(TAG, "Komut algılandı")
            command()
        }
    }

    private inner class Listener : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            if (onCommand != null) _status.value = VoiceStatus.LISTENING
        }

        override fun onPartialResults(partialResults: Bundle?) = onTexts(partialResults)

        override fun onResults(results: Bundle?) {
            onTexts(results)
            schedule(RESTART_MS)
        }

        override fun onError(error: Int) {
            if (onCommand == null) return
            when (error) {
                // Kimse konuşmadı ya da söylenen anlaşılmadı: normal, dinlemeye devam.
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> schedule(RESTART_MS)
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> _status.value = VoiceStatus.NO_PERMISSION
                ERROR_LANGUAGE_NOT_SUPPORTED, ERROR_LANGUAGE_UNAVAILABLE -> {
                    Log.w(TAG, "Türkçe tanıma yok (hata $error)")
                    _status.value = VoiceStatus.NO_TURKISH
                }
                else -> {
                    Log.w(TAG, "Ses tanıma hatası $error, yeniden denenecek")
                    _status.value = when (error) {
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                        SpeechRecognizer.ERROR_SERVER -> VoiceStatus.NETWORK_ERROR
                        else -> VoiceStatus.STARTING
                    }
                    release() // servis takılmış olabilir: temiz başla
                    schedule(RETRY_MS)
                }
            }
        }

        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private companion object {
        const val TAG = "SafeZoneVoice"
        const val RESTART_MS = 50L
        const val RETRY_MS = 2_000L

        // SpeechRecognizer sabitleri API 31'de geldi; değerleri burada.
        const val ERROR_LANGUAGE_NOT_SUPPORTED = 12
        const val ERROR_LANGUAGE_UNAVAILABLE = 13

        val INTENT: Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, arrayListOf("bildir"))
            }
        }
    }
}
