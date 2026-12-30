package com.example.myapplication.data.remote

import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.concurrent.TimeUnit

/** Retrofit + OkHttp kurulumu. */
object ApiClient {

    /**
     * explicitNulls = false: null alanlar gönderilmez (ör. hız bilinmiyorsa "speed" hiç yazılmaz).
     * ignoreUnknownKeys = true: sunucu ileride yeni alan eklerse uygulama bozulmaz.
     */
    val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    fun create(baseUrl: HttpUrl): SafeZoneApi {
        val okHttp = OkHttpClient.Builder()
            .connectTimeout(ApiConfig.CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(ApiConfig.READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
        return Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(okHttp)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(SafeZoneApi::class.java)
    }
}
