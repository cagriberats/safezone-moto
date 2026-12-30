package com.example.myapplication.data.remote

import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Query

/** FastAPI endpoint'leri. Adres ApiConfig'ten gelir; burada sadece göreli yollar var. */
interface SafeZoneApi {

    /** Sunucu ayakta mı? Model ve veritabanı durumunu da söyler. */
    @GET("health")
    suspend fun health(): HealthDto

    @POST("hazards")
    suspend fun createHazard(@Body body: HazardCreateDto): HazardDto

    /** En yeni kayıt önce. Sunucu limit için en fazla 500 kabul eder. */
    @GET("hazards")
    suspend fun listHazards(
        @Query("limit") limit: Int = 500,
        @Query("offset") offset: Int = 0,
    ): HazardListResponseDto

    /** radius_m en fazla 5000. */
    @GET("hazards/nearby")
    suspend fun nearbyHazards(
        @Query("lat") latitude: Double,
        @Query("lon") longitude: Double,
        @Query("radius_m") radiusM: Double,
        @Query("limit") limit: Int = 50,
    ): NearbyHazardResponseDto

    /** En hızlı ve en güvenli rota. */
    @POST("route")
    suspend fun route(@Body body: RouteRequestDto): RouteResponseDto

    /** Noktaya en yakın araç yolu. */
    @GET("route/snap")
    suspend fun snapToRoad(@Query("lat") latitude: Double, @Query("lon") longitude: Double): SnapResponseDto

    /** XGBoost tahmini: tam 10 örnek (model çerçevesi, g ve rad/sn) + hız (m/sn). */
    @POST("predict")
    suspend fun predict(@Body body: PredictRequestDto): PredictResponseDto
}
