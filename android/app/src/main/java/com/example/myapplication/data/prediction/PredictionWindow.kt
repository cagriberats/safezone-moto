package com.example.myapplication.data.prediction

/**
 * Modelin 10 örneklik penceresini hazırlar.
 *
 * Eğitim verisi saniyede ~5 örnekle toplanmış görünüyor (kaynak veri setinin makalesinde 5 Hz;
 * kesin doğrulanamadı). ESP32 20 Hz gönderdiği için örnekler ~200 ms aralıkla seyreltilir;
 * böylece 10 örnek, eğitimdeki gibi ~2 saniyeyi kapsar. Her [step] yeni örnekte (≈1 sn)
 * bir tahmin penceresi üretilir.
 *
 * Veri boşluğu (paket kaybı, yeniden bağlanma) [maxGapMs]'yi aşarsa pencere sıfırlanır:
 * zaman olarak kopuk örnekler aynı pencereye konmaz.
 */
class PredictionWindow(
    private val size: Int = 10,
    private val intervalMs: Long = 200,
    private val step: Int = 5,
    private val maxGapMs: Long = 600,
) {
    private val samples = ArrayDeque<ModelSample>()
    private var lastAcceptedAt: Long? = null
    private var sinceLastWindow = 0

    val fill: Int get() = samples.size

    fun reset() {
        samples.clear()
        lastAcceptedAt = null
        sinceLastWindow = 0
    }

    /** @return tahmin için hazır 10 örnek (eskiden yeniye) ya da null. */
    fun add(deviceTimeMs: Long, sample: ModelSample): List<ModelSample>? {
        val last = lastAcceptedAt
        if (last != null) {
            val dt = deviceTimeMs - last
            if (dt < 0 || dt > maxGapMs) reset()
            else if (dt < intervalMs - TOLERANCE_MS) return null // seyreltme: bu örneği atla
        }
        lastAcceptedAt = deviceTimeMs
        samples.addLast(sample)
        if (samples.size > size) samples.removeFirst()
        sinceLastWindow++
        if (samples.size == size && sinceLastWindow >= step) {
            sinceLastWindow = 0
            return samples.toList()
        }
        return null
    }

    private companion object {
        /** 20 Hz'de örnekler 50 ms aralıklı; 200 ms'ye en yakın örneği kaçırmamak için pay. */
        const val TOLERANCE_MS = 25L
    }
}
