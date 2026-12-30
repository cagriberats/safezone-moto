package com.example.myapplication.data.repository

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.example.myapplication.data.model.ConnectionStatus
import com.example.myapplication.data.model.GeoPoint
import com.example.myapplication.data.system.PermissionStatusProvider
import com.google.android.gms.location.LocationAvailability
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Gerçek GPS: Google Play Services Fused Location Provider. */
class FusedLocationRepository(
    context: Context,
    private val permissions: PermissionStatusProvider,
) : LocationRepository {

    private val client = LocationServices.getFusedLocationProviderClient(context)

    private val _status = MutableStateFlow(ConnectionStatus.DISCONNECTED)
    override val status: StateFlow<ConnectionStatus> = _status

    private val _location = MutableStateFlow<GeoPoint?>(null)
    override val location: StateFlow<GeoPoint?> = _location

    private val _speed = MutableStateFlow<Float?>(null)
    override val speedKmh: StateFlow<Float?> = _speed

    private val clients = mutableSetOf<String>()
    private var updatesActive = false

    // Saniyede bir güncelleme; emülatörün rota simülasyonu da ~1 Hz konum gönderir.
    private val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, UPDATE_INTERVAL_MS)
        .setMinUpdateIntervalMillis(UPDATE_INTERVAL_MS / 2)
        .setMinUpdateDistanceMeters(0f)
        .setWaitForAccurateLocation(false)
        .build()

    /**
     * Bayat veri bekçisi: bir süre yeni konum gelmezse "Bağlı" görünmeye ve son hızı
     * göstermeye devam etmeyelim (bu fiilen sahte veri olurdu).
     */
    private val mainHandler = Handler(Looper.getMainLooper())
    private val staleCheck = Runnable {
        if (updatesActive) {
            Log.d(TAG, "Son ${STALE_AFTER_MS} ms içinde konum gelmedi -> SEARCHING")
            _status.value = ConnectionStatus.SEARCHING
            _speed.value = null
        }
    }

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            result.lastLocation?.let(::publish)
        }

        override fun onLocationAvailability(availability: LocationAvailability) {
            Log.d(TAG, "Konum erişilebilir: ${availability.isLocationAvailable}")
            if (!availability.isLocationAvailable) {
                _status.value = ConnectionStatus.SEARCHING
                _speed.value = null
            }
        }
    }

    override fun start(client: String) {
        clients += client
        Log.d(TAG, "start($client) istemciler=$clients")
        ensureUpdates()
    }

    override fun stop(client: String) {
        clients -= client
        Log.d(TAG, "stop($client) istemciler=$clients")
        if (clients.isEmpty()) stopUpdates()
    }

    override fun retry() = ensureUpdates()

    @SuppressLint("MissingPermission") // İzin hemen üstte kontrol ediliyor.
    private fun ensureUpdates() {
        if (clients.isEmpty() || updatesActive) return
        if (!permissions.hasLocationPermission()) {
            _status.value = ConnectionStatus.NO_PERMISSION
            return
        }
        try {
            client.requestLocationUpdates(request, callback, Looper.getMainLooper())
            updatesActive = true
            _status.value = ConnectionStatus.SEARCHING
            Log.d(TAG, "Konum güncellemeleri BAŞLADI")
        } catch (e: SecurityException) {
            // İzin tam bu anda geri alınırsa çökmek yerine durumu bildir.
            Log.w(TAG, "Konum izni yok", e)
            _status.value = ConnectionStatus.NO_PERMISSION
        }
    }

    private fun stopUpdates() {
        if (updatesActive) {
            client.removeLocationUpdates(callback)
            Log.d(TAG, "Konum güncellemeleri DURDU")
        }
        updatesActive = false
        mainHandler.removeCallbacks(staleCheck)
        _status.value = ConnectionStatus.DISCONNECTED
        _speed.value = null
        // GPS kapalıyken eski konum "güncel" gibi kullanılmasın (ör. Bildir ekranı).
        _location.value = null
    }

    private fun publish(location: Location) {
        val speed = speedKmhOrNull(location.hasSpeed(), location.speed)
        Log.d(
            TAG,
            "fix lat=${location.latitude} lon=${location.longitude} " +
                "hasSpeed=${location.hasSpeed()} speed=${location.speed} m/s -> ${speed} km/sa " +
                "acc=${location.accuracy}",
        )
        _location.value = GeoPoint(location.latitude, location.longitude)
        _speed.value = speed
        _status.value = ConnectionStatus.CONNECTED

        mainHandler.removeCallbacks(staleCheck)
        mainHandler.postDelayed(staleCheck, STALE_AFTER_MS)
    }

    private companion object {
        const val TAG = "FusedLocationRepo"
        const val UPDATE_INTERVAL_MS = 1_000L
        const val STALE_AFTER_MS = 5_000L
    }
}
