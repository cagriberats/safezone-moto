package com.example.myapplication

import com.example.myapplication.data.model.GeoPoint
import com.example.myapplication.data.region.ServiceRegion
import com.example.myapplication.data.remote.ApiError
import com.example.myapplication.data.remote.ApiResult
import com.example.myapplication.data.remote.apiCallWithRetry
import com.example.myapplication.ui.map.MapViewModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.ConnectException
import java.net.SocketTimeoutException

class ServiceRegionAndRetryTest {

    /** Uygulamanın kullandığı dosyanın aynısı (birim testleri app/ klasöründe çalışır). */
    private val region = ServiceRegion.fromGeoJson(File("src/main/assets/kocaeli.geojson").readText())

    @Test
    fun kocaeliDistrictsAreInside() {
        listOf(
            "İzmit" to GeoPoint(40.7654, 29.9408),
            "Gebze" to GeoPoint(40.8027, 29.4307),
            "Kandıra" to GeoPoint(41.0706, 30.1528),
            "Karamürsel" to GeoPoint(40.6917, 29.6158),
            "Kartepe" to GeoPoint(40.7538, 30.0247),
            "Darıca" to GeoPoint(40.7694, 29.3753),
        ).forEach { (name, p) -> assertTrue(name, region.contains(p)) }
    }

    @Test
    fun neighboursSeaAndFarAwayAreOutside() {
        listOf(
            "Tuzla/İstanbul" to GeoPoint(40.8160, 29.3010),
            "Sapanca/Sakarya" to GeoPoint(40.6917, 30.2683),
            "Yalova" to GeoPoint(40.6550, 29.2769),
            "İzmit Körfezi ortası" to GeoPoint(40.735, 29.70),
            "Karadeniz" to GeoPoint(41.30, 30.0),
            "Fatih/İstanbul" to GeoPoint(41.008238, 28.978359),
            "Emülatör varsayılanı (Mountain View)" to GeoPoint(37.4220, -122.0840),
        ).forEach { (name, p) -> assertFalse(name, region.contains(p)) }
    }

    /** Sunucudaki testle aynı noktalar: kıyıdan ~40 m denize düşen GPS kabul, ~335 m açık ret. */
    @Test
    fun coastalToleranceMatchesBackend() {
        assertTrue(region.contains(GeoPoint(40.7596, 29.92)))
        assertFalse(region.contains(GeoPoint(40.7558, 29.92)))
        assertFalse(region.strictlyContains(GeoPoint(40.7596, 29.92)))
    }

    @Test
    fun retriesTransientErrorsAtMostTwice() = runBlocking {
        var calls = 0
        val result = apiCallWithRetry<Int>("test", maxRetries = 2, baseDelayMs = 1) {
            calls++
            throw ConnectException("refused")
        }
        assertEquals(3, calls) // 1 deneme + 2 tekrar, sonra durur
        assertEquals(ApiResult.Failure(ApiError.Unreachable), result)
    }

    @Test
    fun recoversWhenServerComesBack() = runBlocking {
        var calls = 0
        val result = apiCallWithRetry("test", maxRetries = 2, baseDelayMs = 1) {
            calls++
            if (calls == 1) throw SocketTimeoutException("timeout") else 42
        }
        assertEquals(2, calls)
        assertEquals(ApiResult.Success(42), result)
    }

    @Test
    fun doesNotRetryPermanentErrors() = runBlocking {
        var calls = 0
        apiCallWithRetry<Int>("test", maxRetries = 2, baseDelayMs = 1) {
            calls++
            throw IllegalArgumentException("bad json")
        }
        assertEquals(1, calls)
    }

    @Test
    fun pollingBacksOffAndIsCapped() {
        assertEquals(30_000L, MapViewModel.nextDelayMs(0))
        assertEquals(60_000L, MapViewModel.nextDelayMs(1))
        assertEquals(120_000L, MapViewModel.nextDelayMs(2))
        assertEquals(240_000L, MapViewModel.nextDelayMs(3))
        assertEquals(300_000L, MapViewModel.nextDelayMs(4))
        assertEquals(300_000L, MapViewModel.nextDelayMs(50))
    }
}
