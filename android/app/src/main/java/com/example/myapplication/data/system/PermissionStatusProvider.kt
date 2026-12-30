package com.example.myapplication.data.system

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/** İzinlerin GERÇEK durumunu okur (izin istemez, sadece kontrol eder). */
class PermissionStatusProvider(private val context: Context) {

    fun hasLocationPermission(): Boolean =
        isGranted(Manifest.permission.ACCESS_FINE_LOCATION) ||
            isGranted(Manifest.permission.ACCESS_COARSE_LOCATION)

    fun hasBluetoothPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            isGranted(Manifest.permission.BLUETOOTH_SCAN) &&
                isGranted(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            // Android 11 ve altında Bluetooth izinleri kurulumda verilir, ama BLE TARAMASI kesin konum izni
            // olmadan hiç sonuç döndürmez ("cihaz bulunamadı" gibi görünür).
            isGranted(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    fun hasMicrophonePermission(): Boolean = isGranted(Manifest.permission.RECORD_AUDIO)

    private fun isGranted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
