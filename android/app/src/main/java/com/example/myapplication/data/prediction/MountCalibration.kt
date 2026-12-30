package com.example.myapplication.data.prediction

import com.example.myapplication.data.sensor.ImuSample
import kotlin.math.abs
import kotlin.math.sqrt

/** Basit 3B vektör (sensör/model eksen dönüşümleri için). */
data class Vec3(val x: Double, val y: Double, val z: Double) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(k: Double) = Vec3(x * k, y * k, z * k)
    infix fun dot(o: Vec3) = x * o.x + y * o.y + z * o.z
    infix fun cross(o: Vec3) = Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    val length: Double get() = sqrt(this dot this)
    fun normalized(): Vec3? = length.takeIf { it > 1e-9 }?.let { this * (1.0 / it) }
}

/** ESP32 kartındaki MPU6050'nin eksenleri (kart üzerinde yazan X/Y oklarına göre, Z = kartın üstü). */
enum class BoardAxis(val vector: Vec3) {
    POS_X(Vec3(1.0, 0.0, 0.0)), NEG_X(Vec3(-1.0, 0.0, 0.0)),
    POS_Y(Vec3(0.0, 1.0, 0.0)), NEG_Y(Vec3(0.0, -1.0, 0.0)),
    POS_Z(Vec3(0.0, 0.0, 1.0)), NEG_Z(Vec3(0.0, 0.0, -1.0)),
}

/** Modelin beklediği eksen ve birimlerdeki bir örnek. */
data class ModelSample(
    /** İvme, g. iPhone (CoreMotion) işaret kuralı: durgunken yukarı bakan eksen -1 g okur. */
    val ax: Double, val ay: Double, val az: Double,
    /** Açısal hız, rad/sn. */
    val gx: Double, val gy: Double, val gz: Double,
)

/**
 * Sensör eksenlerini modelin eğitildiği eksenlere çevirir.
 *
 * Eğitim verisi (Kaggle "pothole-sensor-data", iPhone ile toplanmış) incelendiğinde telefon dik
 * duruyor: yerçekimi Y ekseninde (≈ -0.96 g). Bu yüzden model çerçevesi:
 *   Y = yukarı, Z = geriye (ekrandan sürücüye doğru), X = sağ  (sağ el kuralı: X = Y × Z)
 * Eğitim verisindeki telefonun küçük eğimi (Z ≈ +0.2 g) burada eklenmez; bu bilinen bir farktır.
 *
 * [up]: sensör çerçevesinde yukarı yön (durgunken ölçülen yerçekimi tepkisinden).
 * [forward]: kullanıcının seçtiği, motosikletin ilerisine bakan kart ekseni.
 */
class MountCalibration private constructor(
    private val right: Vec3,
    private val up: Vec3,
    private val back: Vec3,
    private val gyroBiasDps: Vec3,
) {
    fun toModelFrame(s: ImuSample): ModelSample {
        val f = Vec3(s.axG, s.ayG, s.azG) // MPU6050: özgül kuvvet, yukarı eksen +1 g
        // MPU6050 jiroskobu dururken de birkaç °/sn sapma okur (bu kartta Z ≈ -3 °/sn); ölçülen sapma çıkarılır.
        val w = (Vec3(s.gxDps, s.gyDps, s.gzDps) - gyroBiasDps) * DEG_TO_RAD
        return ModelSample(
            // CoreMotion ham ivme = -(özgül kuvvet)
            ax = -(f dot right), ay = -(f dot up), az = -(f dot back),
            gx = w dot right, gy = w dot up, gz = w dot back,
        )
    }

    companion object {
        private const val DEG_TO_RAD = Math.PI / 180.0

        /** İleri ekseni yukarıya bu açıdan (≈) daha yakınsa yatay yön güvenilir bulunamaz. */
        private const val MIN_HORIZONTAL_COMPONENT = 0.5 // sin(30°)

        /** null: seçilen ileri eksen yukarıyla neredeyse aynı doğrultuda (geçersiz seçim). */
        fun create(up: Vec3, forward: BoardAxis, gyroBiasDps: Vec3 = Vec3(0.0, 0.0, 0.0)): MountCalibration? {
            val u = up.normalized() ?: return null
            val e = forward.vector
            val horizontal = e - u * (e dot u)
            if (horizontal.length < MIN_HORIZONTAL_COMPONENT) return null
            val fwd = horizontal.normalized() ?: return null
            val back = fwd * -1.0
            val right = u cross back
            return MountCalibration(right = right, up = u, back = back, gyroBiasDps = gyroBiasDps)
        }
    }
}

/** Hareketsizken yapılan ölçüm: yukarı yön (birim vektör) ve jiroskop sapması (°/sn). */
data class StillMeasurement(val up: Vec3, val gyroBiasDps: Vec3)

/**
 * Durgunken yukarı yönü ve jiroskop sapmasını ölçer. Son [windowSize] örnekte (20 Hz'de 2 sn)
 * ivme ≈ 1 g ve her eksende ivme/jiroskop değişkenliği düşükse cihaz hareketsiz kabul edilir.
 * Jiroskopun MUTLAK değerine bakılmaz: MPU6050 dururken de birkaç °/sn sapma okur.
 */
class GravityEstimator(private val windowSize: Int = 40) {
    private val buffer = ArrayDeque<ImuSample>()

    fun reset() = buffer.clear()

    fun add(s: ImuSample): StillMeasurement? {
        val plausible = s.gyroMagnitudeDps < MAX_GYRO_DPS && abs(s.accelMagnitudeG - 1.0) < MAX_G_DEVIATION
        if (!plausible) {
            buffer.clear()
            return null
        }
        buffer.addLast(s)
        if (buffer.size > windowSize) buffer.removeFirst()
        if (buffer.size < windowSize) return null

        val accel = listOf<(ImuSample) -> Double>({ it.axG }, { it.ayG }, { it.azG }).map { stats(it) }
        val gyro = listOf<(ImuSample) -> Double>({ it.gxDps }, { it.gyDps }, { it.gzDps }).map { stats(it) }
        if (accel.any { it.second > MAX_AXIS_STD_G } || gyro.any { it.second > MAX_GYRO_STD_DPS }) return null
        val up = Vec3(accel[0].first, accel[1].first, accel[2].first).normalized() ?: return null
        return StillMeasurement(up, Vec3(gyro[0].first, gyro[1].first, gyro[2].first))
    }

    /** (ortalama, standart sapma) */
    private fun stats(pick: (ImuSample) -> Double): Pair<Double, Double> {
        val n = buffer.size.toDouble()
        val m = buffer.sumOf(pick) / n
        return m to sqrt(buffer.sumOf { (pick(it) - m).let { d -> d * d } } / n)
    }

    private companion object {
        /** Sapma bunun üstündeyse sensör arızalı/aşırı hareketli sayılır. */
        const val MAX_GYRO_DPS = 15.0
        const val MAX_G_DEVIATION = 0.1
        const val MAX_AXIS_STD_G = 0.02
        const val MAX_GYRO_STD_DPS = 1.5
    }
}
