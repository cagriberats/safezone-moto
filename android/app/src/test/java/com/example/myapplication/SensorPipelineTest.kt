package com.example.myapplication

import com.example.myapplication.data.model.GeoPoint
import com.example.myapplication.data.prediction.AutoRecordPolicy
import com.example.myapplication.data.prediction.AutoRecordSkip
import com.example.myapplication.data.prediction.BoardAxis
import com.example.myapplication.data.prediction.GravityEstimator
import com.example.myapplication.data.prediction.ModelSample
import com.example.myapplication.data.prediction.MountCalibration
import com.example.myapplication.data.prediction.PredictionWindow
import com.example.myapplication.data.prediction.StillMeasurement
import com.example.myapplication.data.prediction.Vec3
import com.example.myapplication.data.remote.PredictRequestDto
import com.example.myapplication.data.remote.PredictSampleDto
import com.example.myapplication.data.repository.LiveSensorRepository
import com.example.myapplication.data.sensor.ImuDeviceInfo
import com.example.myapplication.data.sensor.ImuProtocol
import com.example.myapplication.data.sensor.ImuSample
import com.example.myapplication.data.sensor.PacketLossTracker
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SensorPipelineTest {

    // ---- BLE paketi: firmware'deki bayt düzeniyle birebir ----

    /** Firmware'in yaptığı gibi little-endian paket üretir. */
    private fun firmwarePacket(seq: Int, timeMs: Long, vararg v: Int, flags: Int = 0, version: Int = 1): ByteArray {
        val p = ByteArray(20)
        p[0] = version.toByte(); p[1] = flags.toByte()
        p[2] = (seq and 0xFF).toByte(); p[3] = (seq shr 8 and 0xFF).toByte()
        for (i in 0 until 4) p[4 + i] = (timeMs shr (8 * i) and 0xFF).toByte()
        v.forEachIndexed { i, x -> p[8 + 2 * i] = (x and 0xFF).toByte(); p[9 + 2 * i] = (x shr 8 and 0xFF).toByte() }
        return p
    }

    /** Firmware'deki snprintf çıktısının aynısı. */
    private val firmwareInfo = """{"fw":"safezone-imu/1.0","proto":1,"rate_hz":20,"accel_lsb_per_g":8192,"gyro_lsb_per_dps":65.5,"mpu_ok":true,"whoami":"0x68"}"""

    @Test
    fun parsesFirmwarePacketIncludingNegativeValues() {
        val p = ImuProtocol.parsePacket(firmwarePacket(seq = 0xABCD, timeMs = 4_000_000_000L, 8192, -8192, -1, 655, -655, 32767, flags = 1))
        assertNotNull(p); p!!
        assertEquals(0xABCD, p.seq)
        assertEquals(4_000_000_000L, p.deviceTimeMs) // uint32 işaretsiz okunmalı
        assertTrue(p.readErrorFlag)
        assertEquals(listOf(8192, -8192, -1, 655, -655, 32767), listOf(p.ax, p.ay, p.az, p.gx, p.gy, p.gz))
    }

    @Test
    fun rejectsWrongSizeOrVersion() {
        assertNull(ImuProtocol.parsePacket(ByteArray(19)))
        assertNull(ImuProtocol.parsePacket(firmwarePacket(1, 0, 0, 0, 0, 0, 0, 0, version = 2)))
        // Eski sketch'in CSV metni ("-15776,-772,...") ikili paket değildir.
        assertNull(ImuProtocol.parsePacket("-15776,-772,1348,78,23,-440,26.65".toByteArray()))
    }

    @Test
    fun convertsRawCountsWithScalesFromInfo() {
        val info = ImuProtocol.parseInfo(firmwareInfo)
        assertNotNull(info); info!!
        assertEquals(20, info.rateHz)
        assertTrue(info.mpuOk)
        val s = ImuProtocol.parsePacket(firmwarePacket(1, 50, 8192, 0, -4096, 655, 0, -131))!!.toSample(info, 0)
        assertEquals(1.0, s.axG, 1e-9)
        assertEquals(-0.5, s.azG, 1e-9)
        assertEquals(10.0, s.gxDps, 1e-9)
        assertEquals(-2.0, s.gzDps, 1e-9)
    }

    @Test
    fun rejectsBrokenInfo() {
        assertNull(ImuProtocol.parseInfo("SafeZone Moto Ready")) // eski sketch'in metni
        assertNull(ImuProtocol.parseInfo(firmwareInfo.replace("8192", "0")))
    }

    @Test
    fun countsLostPacketsAcrossWrapAndIgnoresRestart() {
        val t = PacketLossTracker()
        listOf(0, 1, 2, 5).forEach { t.onPacket(it) }
        assertEquals(2, t.lost)
        t.reset()
        listOf(65534, 1).forEach { t.onPacket(it) } // 65535 ve 0 kayıp
        assertEquals(2, t.lost)
        t.reset()
        listOf(10, 30_000).forEach { t.onPacket(it) } // ESP32 yeniden başladı: kayıp sayılmaz
        assertEquals(0, t.lost)
        assertEquals(2, t.received)
    }

    // ---- Kalibrasyon: GERÇEK ESP32 kaydı (2026-12-06, eski sketch, ±2 g / ±250 °/sn) ----

    private fun realRecording(): List<ImuSample> {
        val text = javaClass.classLoader!!.getResourceAsStream("esp32_recorded_still.csv")!!.bufferedReader().readText()
        return text.lines().drop(1).filter { it.isNotBlank() }.mapIndexed { i, line ->
            val c = line.split(',')
            ImuSample(
                seq = i, deviceTimeMs = i * 50L, receivedAtMillis = 0,
                axG = c[1].toDouble() / 16384, ayG = c[2].toDouble() / 16384, azG = c[3].toDouble() / 16384,
                gxDps = c[4].toDouble() / 131, gyDps = c[5].toDouble() / 131, gzDps = c[6].toDouble() / 131,
            )
        }
    }

    private fun measureStill(samples: List<ImuSample>): StillMeasurement? {
        val g = GravityEstimator()
        return samples.firstNotNullOfOrNull { g.add(it) }
    }

    @Test
    fun realRecordingIsDetectedAsStillWithGyroBias() {
        val m = measureStill(realRecording())
        assertNotNull("Gerçek durgun kayıt hareketsiz kabul edilmeli (jiroskop sapmasına rağmen)", m); m!!
        // Bu kartta yerçekimi -X yönünde: kartın X oku aşağı bakıyor.
        assertTrue("up.x=${m.up.x}", m.up.x < -0.98)
        // Jiroskop Z sapması ≈ -3.2 °/sn (dururken).
        assertEquals(-3.2, m.gyroBiasDps.z, 0.3)
    }

    @Test
    fun movingSamplesAreNotTakenAsStill() {
        val shaky = realRecording().mapIndexed { i, s -> if (i % 2 == 0) s.copy(azG = s.azG + 0.2) else s }
        assertNull(measureStill(shaky))
    }

    @Test
    fun realRecordingMapsToModelFrameLikeTrainingPhone() {
        val samples = realRecording()
        val m = measureStill(samples)!!
        val cal = MountCalibration.create(m.up, BoardAxis.POS_Y, m.gyroBiasDps)
        assertNotNull(cal); cal!!
        val model = samples.map(cal::toModelFrame)
        // Eğitimdeki iPhone gibi: yerçekimi Y'de, negatif (≈ -1 g); diğer eksenler ≈ 0.
        assertEquals(-0.97, model.map { it.ay }.average(), 0.03)
        assertEquals(0.0, model.map { it.ax }.average(), 0.02)
        assertEquals(0.0, model.map { it.az }.average(), 0.02)
        // Sapma çıkarıldıktan sonra durgun jiroskobun ORTALAMASI ≈ 0 rad/sn. (Tek tek örneklerde gerçek
        // gürültü sıçramaları var, ~0.07 rad/sn'ye kadar; o yüzden ortalamaya bakılır.)
        listOf(model.map { it.gx }, model.map { it.gy }, model.map { it.gz }).forEach {
            assertEquals(0.0, it.average(), 0.005)
        }
        // Karşılaştırma: sapma çıkarılmasaydı ≈ 3.2 °/sn ≈ 0.056 rad/sn kalırdı. Sapma kartın Z ekseninde;
        // kartın X'i aşağı, ileri +Y iken kart Z = model "sağ" (X) ekseni.
        val noBias = MountCalibration.create(m.up, BoardAxis.POS_Y)!!
        assertEquals(-0.056, samples.map { noBias.toModelFrame(it).gx }.average(), 0.006)
    }

    @Test
    fun forwardAxisAlongGravityIsRejected() {
        assertNull(MountCalibration.create(Vec3(-1.0, 0.0, 0.0), BoardAxis.NEG_X))
        assertNull(MountCalibration.create(Vec3(-1.0, 0.0, 0.0), BoardAxis.POS_X))
        assertNotNull(MountCalibration.create(Vec3(-1.0, 0.0, 0.0), BoardAxis.POS_Z))
    }

    @Test
    fun forwardAccelerationAndRotationsLandOnExpectedModelAxes() {
        // Kart düz: Z yukarı, ileri = +X.
        val cal = MountCalibration.create(Vec3(0.0, 0.0, 1.0), BoardAxis.POS_X)!!
        val accel = cal.toModelFrame(ImuSample(0, 0, 0, 0.3, 0.0, 1.0, 0.0, 0.0, 0.0))
        assertEquals(-1.0, accel.ay, 1e-9) // yerçekimi
        assertEquals(0.3, accel.az, 1e-9) // ileri ivme → model Z (ileri = -Z)
        assertEquals(0.0, accel.ax, 1e-9)
        // Yukarı eksen etrafında dönüş (sapma/yaw) → model gy.
        val yaw = cal.toModelFrame(ImuSample(0, 0, 0, 0.0, 0.0, 1.0, 0.0, 0.0, 57.29577951308232))
        assertEquals(1.0, yaw.gy, 1e-9)
    }

    // ---- 10 örneklik pencere (5 Hz'e seyreltme) ----

    private val zero = ModelSample(0.0, -1.0, 0.0, 0.0, 0.0, 0.0)

    @Test
    fun windowDecimatesTo5HzAndSlidesEverySecond() {
        val w = PredictionWindow()
        val ready = (0 until 80).mapNotNull { i -> w.add(i * 50L, zero)?.let { i * 50L } } // 20 Hz, 4 sn
        // İlk pencere 10. kabul edilen örnekte (t=1800 ms), sonra her 5 örnekte (1 sn).
        assertEquals(listOf(1800L, 2800L, 3800L), ready)
    }

    @Test
    fun windowResetsOnGapOrTimeGoingBack() {
        val w = PredictionWindow()
        (0 until 9).forEach { w.add(it * 200L, zero) }
        assertEquals(9, w.fill)
        w.add(9 * 200L + 1_000, zero) // 1.2 sn boşluk
        assertEquals(1, w.fill)
        w.add(100, zero) // ESP32 yeniden başladı (millis geri gitti)
        assertEquals(1, w.fill)
    }

    // ---- Otomatik kayıt kuralları ----

    @Test
    fun autoRecordPolicyAppliesAllRules() {
        val p = AutoRecordPolicy()
        val izmit = GeoPoint(40.7654, 29.9408)
        val inside: (GeoPoint) -> Boolean = { true }
        fun check(conf: Double = 90.0, speed: Double = 30.0, loc: GeoPoint? = izmit, locAt: Long? = 10_000, region: (GeoPoint) -> Boolean = inside, now: Long = 10_000) =
            p.check(conf, speed, loc, locAt, region, now)

        assertEquals(AutoRecordSkip.LOW_CONFIDENCE, check(conf = 79.9))
        assertEquals(AutoRecordSkip.TOO_SLOW, check(speed = 9.0))
        assertEquals(AutoRecordSkip.NO_LOCATION, check(loc = null))
        assertEquals(AutoRecordSkip.STALE_LOCATION, check(locAt = 1_000))
        assertEquals(AutoRecordSkip.OUTSIDE_REGION, check(region = { false }))
        assertNull(check())

        p.onRecorded(izmit, 10_000)
        assertEquals(AutoRecordSkip.COOLDOWN, check(now = 20_000, locAt = 20_000))
        // 15 sn sonra ama aynı yerde
        assertEquals(AutoRecordSkip.TOO_CLOSE, check(now = 30_000, locAt = 30_000, loc = GeoPoint(40.7655, 29.9408)))
        // 15 sn sonra ve ~110 m ötede
        assertNull(check(now = 30_000, locAt = 30_000, loc = GeoPoint(40.7664, 29.9408)))
    }

    @Test
    fun sensorRetryDelayGrowsAndCaps() {
        assertEquals(listOf(2, 4, 8, 15, 15), (1..5).map { LiveSensorRepository.retryDelaySeconds(it) })
    }

    // ---- Uçtan uca (sunucusuz): gerçek kayıt → /predict gövdesi ----

    @Test
    fun realRecordingProducesValidPredictRequest() {
        val samples = realRecording()
        val m = measureStill(samples)!!
        val cal = MountCalibration.create(m.up, BoardAxis.POS_Y, m.gyroBiasDps)!!
        val w = PredictionWindow()
        val window = samples.firstNotNullOf { w.add(it.deviceTimeMs, cal.toModelFrame(it)) }
        assertEquals(10, window.size)
        val body = PredictRequestDto(
            speed = 0.0, // kayıt masada, hareketsiz yapıldı: gerçek hız 0
            samples = window.map { PredictSampleDto(it.ax, it.ay, it.az, it.gx, it.gy, it.gz) },
        )
        val json = Json.encodeToString(PredictRequestDto.serializer(), body)
        assertTrue(json.contains("\"accelerometerY\""))
        // Sunucu testinde kullanmak için kaydet (build klasörü; git'e girmez).
        File("build/test-output").mkdirs()
        File("build/test-output/predict_request_real_still.json").writeText(json)
        assertFalse(json.contains("NaN"))
    }

    @Suppress("unused")
    private fun info(rate: Int = 20) = ImuDeviceInfo("t", 1, rate, 8192.0, 65.5, true)
}
