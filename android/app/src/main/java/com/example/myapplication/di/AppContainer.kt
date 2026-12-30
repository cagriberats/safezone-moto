package com.example.myapplication.di

import android.content.Context
import com.example.myapplication.data.navigation.RouteNavigator
import com.example.myapplication.data.region.ServiceRegion
import com.example.myapplication.data.ride.RideMarks
import com.example.myapplication.data.remote.ApiClient
import com.example.myapplication.data.remote.ApiConfig
import com.example.myapplication.data.repository.ApiHazardRepository
import com.example.myapplication.data.repository.FusedLocationRepository
import com.example.myapplication.data.repository.HazardRepository
import com.example.myapplication.data.repository.LocationRepository
import com.example.myapplication.data.repository.LiveRoadAnalysisRepository
import com.example.myapplication.data.repository.LiveSensorRepository
import com.example.myapplication.data.repository.RoadAnalysisRepository
import com.example.myapplication.data.repository.SensorRepository
import com.example.myapplication.data.sensor.BleSensorLink
import com.example.myapplication.data.sensor.BridgeSensorLink
import com.example.myapplication.data.sensor.SensorLink
import com.example.myapplication.data.sensor.SensorSource
import com.example.myapplication.data.system.PermissionStatusProvider
import com.example.myapplication.data.voice.AndroidVoiceCommandListener
import com.example.myapplication.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Manuel bağımlılık kabı. Gerçek entegrasyonlar geldikçe buradaki Mock sınıflar
 * gerçekleriyle değiştirilir; ekranlar değişmez.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val permissionStatusProvider = PermissionStatusProvider(appContext)

    // GERÇEK
    val locationRepository: LocationRepository =
        FusedLocationRepository(appContext, permissionStatusProvider)

    private val api = ApiConfig.baseUrl?.let(ApiClient::create)

    // GERÇEK: ESP32 + MPU6050. Telefonda Bluetooth LE; debug derlemede ayrıca PC köprüsü (emülatör testi için).
    val sensorRepository: SensorRepository = LiveSensorRepository(
        scope = appScope,
        links = buildMap<SensorSource, SensorLink> {
            put(SensorSource.BLUETOOTH, BleSensorLink(appContext, permissionStatusProvider))
            parseHostPort(BuildConfig.SENSOR_BRIDGE_ADDRESS)?.let { (host, port) ->
                put(SensorSource.PC_BRIDGE, BridgeSensorLink(host, port))
            }
        },
        defaultSource = if (ApiConfig.target == ApiConfig.Target.EMULATOR && BuildConfig.SENSOR_BRIDGE_ADDRESS.isNotBlank()) {
            SensorSource.PC_BRIDGE
        } else {
            SensorSource.BLUETOOTH
        },
    )

    // Hizmet bölgesi: Kocaeli il sınırı (assets/kocaeli.geojson, ~145 KB). İlk kullanımda bir kez okunur.
    val serviceRegion: ServiceRegion by lazy {
        appContext.assets.open("kocaeli.geojson").bufferedReader(Charsets.UTF_8).use { ServiceRegion.fromGeoJson(it.readText()) }
    }

    // GERÇEK: FastAPI /hazards (adres: local.properties → safezone.apiBaseUrl)
    val hazardRepository: HazardRepository = ApiHazardRepository(
        api = api,
        serverAddress = ApiConfig.rawBaseUrl,
    )

    // GERÇEK: FastAPI /route (OpenStreetMap yol ağı + kayıtlı tehlikeler). Süreler trafik içermez.
    val routeNavigator = RouteNavigator(
        scope = appScope,
        api = api,
        locationRepository = locationRepository,
        hazards = hazardRepository.hazards,
        region = { serviceRegion },
    )

    // GERÇEK (deneysel model): ESP32 + GPS hızı → FastAPI /predict; anomalide otomatik model_detection kaydı.
    val roadAnalysisRepository: RoadAnalysisRepository = LiveRoadAnalysisRepository(
        scope = appScope,
        sensorRepository = sensorRepository,
        locationRepository = locationRepository,
        hazardRepository = hazardRepository,
        api = api,
        region = { serviceRegion },
        prefs = appContext.getSharedPreferences("safezone_sensor", Context.MODE_PRIVATE),
    )

    // GERÇEK: sürüşte mikrofondan "bildir" komutu → işaret; sürüş bitince türü sorulup /hazards'a kaydedilir.
    private val ridePrefs = appContext.getSharedPreferences("safezone_ride", Context.MODE_PRIVATE)
    val rideMarks = RideMarks(
        scope = appScope,
        voice = AndroidVoiceCommandListener(appContext, permissionStatusProvider),
        location = { locationRepository.location.value },
        speedKmh = { locationRepository.speedKmh.value },
        inRegion = { serviceRegion.contains(it) },
        create = hazardRepository::create,
        saved = ridePrefs.getString("marks", null),
        save = { ridePrefs.edit().putString("marks", it).apply() },
    )
}

/** "10.0.2.2:8765" → (host, port). Boş ya da hatalıysa null (köprü kapalı). */
private fun parseHostPort(text: String): Pair<String, Int>? {
    val host = text.substringBeforeLast(':', "").trim()
    val port = text.substringAfterLast(':', "").trim().toIntOrNull()
    return if (host.isNotEmpty() && port != null && port in 1..65535) host to port else null
}
