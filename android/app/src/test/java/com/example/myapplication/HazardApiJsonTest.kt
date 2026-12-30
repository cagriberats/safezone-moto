package com.example.myapplication

import com.example.myapplication.data.model.GeoPoint
import com.example.myapplication.data.model.HazardSource
import com.example.myapplication.data.model.HazardType
import com.example.myapplication.data.model.NewHazard
import com.example.myapplication.data.remote.ApiClient
import com.example.myapplication.data.remote.ApiConfig
import com.example.myapplication.data.remote.ApiError
import com.example.myapplication.data.remote.HazardCreateDto
import com.example.myapplication.data.remote.HazardDto
import com.example.myapplication.data.remote.HazardListResponseDto
import com.example.myapplication.data.remote.IsoTimestamp
import com.example.myapplication.data.remote.NearbyHazardResponseDto
import com.example.myapplication.data.remote.toApiError
import com.example.myapplication.data.remote.toDto
import com.example.myapplication.data.remote.toModel
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownServiceException

/**
 * Android modelleri ile FastAPI JSON'unun bire bir uyumu.
 * Örnek yanıtlar gerçek sunucunun (uvicorn) döndürdüğü metinlerden kopyalandı.
 */
class HazardApiJsonTest {
    private val json = ApiClient.json

    @Test
    fun decodesRealListResponse() {
        val body = """{"total":1,"count":1,"items":[{"id":1,"latitude":41.008238,"longitude":28.978359,""" +
            """"speed":37.5,"hazard_type":"pothole","prediction_score":0.912,""" +
            """"created_at":"2026-12-07T20:16:58.618641Z","source":"test","cluster_id":null}]}"""
        val response = json.decodeFromString<HazardListResponseDto>(body)
        val hazard = response.items.single().toModel()

        assertEquals(1L, hazard.id)
        assertEquals(HazardType.POTHOLE, hazard.type)
        assertEquals(HazardSource.TEST, hazard.source)
        assertEquals(GeoPoint(41.008238, 28.978359), hazard.location)
        assertEquals(37.5, hazard.speedKmh!!, 0.0)
        assertEquals(0.912, hazard.confidence!!, 0.0)
        assertEquals(1796674618618L, hazard.timestampMillis)
    }

    @Test
    fun decodesRealNearbyResponse() {
        val body = """{"latitude":41.0084,"longitude":28.9785,"radius_m":200.0,"count":1,"items":[{"id":1,""" +
            """"latitude":41.008238,"longitude":28.978359,"speed":37.5,"hazard_type":"pothole",""" +
            """"prediction_score":0.912,"created_at":"2026-12-07T20:16:58.618641Z","source":"test",""" +
            """"cluster_id":null,"distance_m":21.6}]}"""
        val item = json.decodeFromString<NearbyHazardResponseDto>(body).items.single().toModel()
        assertEquals(21.6, item.distanceMeters, 0.0)
        assertEquals(1L, item.hazard.id)
    }

    @Test
    fun decodesNullableFieldsAndAllEnumValues() {
        val body = """{"id":7,"latitude":39.92077,"longitude":32.85411,"speed":null,"hazard_type":"rough_road",""" +
            """"prediction_score":null,"created_at":"2026-12-07T20:16:58Z","source":"user_report","cluster_id":null}"""
        val hazard = json.decodeFromString<HazardDto>(body).toModel()
        assertEquals(HazardType.ROUGH_ROAD, hazard.type)
        assertEquals(HazardSource.USER_REPORT, hazard.source)
        assertNull(hazard.speedKmh)
        assertNull(hazard.confidence)
        HazardType.entries.forEach { assertEquals(it, it.toDto().toModel()) }
        HazardSource.entries.forEach { assertEquals(it, it.toDto().toModel()) }
    }

    /** Sunucu extra="forbid": gövdede sadece bilinen 6 alan olmalı; null alanlar yazılmamalı. */
    @Test
    fun encodesCreateBodyWithExactBackendFieldNames() {
        val dto = NewHazard(HazardType.POTHOLE, HazardSource.TEST, GeoPoint(41.0, 29.0), speedKmh = 12.5).toDto()
        val obj = json.parseToJsonElement(json.encodeToString(HazardCreateDto.serializer(), dto)).jsonObject

        assertEquals(setOf("latitude", "longitude", "speed", "hazard_type", "source"), obj.keys)
        assertEquals("pothole", obj.str("hazard_type"))
        assertEquals("test", obj.str("source"))
        assertEquals("41.0", obj.str("latitude")) // sayı, metin değil (sunucu strict)
        assertFalse(obj["latitude"]!!.jsonPrimitive.isString)
    }

    @Test
    fun encodesScoreAndUserReport() {
        val dto = NewHazard(
            HazardType.OTHER, HazardSource.USER_REPORT, GeoPoint(1.0, 2.0), confidence = 0.5,
        ).toDto()
        val obj = json.parseToJsonElement(json.encodeToString(HazardCreateDto.serializer(), dto)).jsonObject
        assertEquals(setOf("latitude", "longitude", "hazard_type", "prediction_score", "source"), obj.keys)
        assertEquals("other", obj.str("hazard_type"))
        assertEquals("user_report", obj.str("source"))
    }

    @Test
    fun parsesTimestampVariants() {
        val utc = 1796674618000L
        assertEquals(utc, IsoTimestamp.parseMillis("2026-12-07T20:16:58Z"))
        assertEquals(utc, IsoTimestamp.parseMillis("2026-12-07T20:16:58+00:00"))
        assertEquals(utc, IsoTimestamp.parseMillis("2026-12-07T20:16:58")) // bölge yoksa UTC
        assertEquals(utc, IsoTimestamp.parseMillis("2026-12-07T23:16:58+03:00"))
        assertEquals(utc + 618, IsoTimestamp.parseMillis("2026-12-07T20:16:58.618641+00:00"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidTimestamp() {
        IsoTimestamp.parseMillis("dün akşam")
    }

    @Test
    fun parsesBaseUrl() {
        assertEquals("http://192.168.1.101:8000/", ApiConfig.parseBaseUrl("http://192.168.1.101:8000").toString())
        assertEquals("http://192.168.1.101:8000/", ApiConfig.parseBaseUrl(" http://192.168.1.101:8000/ ").toString())
        assertNull(ApiConfig.parseBaseUrl(""))
        assertNull(ApiConfig.parseBaseUrl("192.168.1.101:8000")) // şema yok
    }

    @Test
    fun mapsExceptionsToUserFacingErrors() {
        assertEquals(ApiError.Unreachable, ConnectException("refused").toApiError())
        assertEquals(ApiError.Timeout, SocketTimeoutException("timeout").toApiError())
        assertEquals(
            ApiError.CleartextBlocked,
            UnknownServiceException("CLEARTEXT communication to 192.168.1.101 not permitted").toApiError(),
        )
    }

    private fun JsonObject.str(key: String) = this[key]!!.jsonPrimitive.content
}
