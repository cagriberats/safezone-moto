package com.example.myapplication.ui.components

import android.Manifest
import android.os.Build
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable

/** BLE tarama/bağlantı izinleri. Android 11 ve altında tarama konum izni ister. */
val BLUETOOTH_PERMISSIONS: Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

/** Sürüş: GPS + ESP32 için gerekli tüm izinler. */
val RIDE_PERMISSIONS: Array<String> =
    (LOCATION_PERMISSIONS + BLUETOOTH_PERMISSIONS + Manifest.permission.RECORD_AUDIO).distinct().toTypedArray()

/** İzin penceresi kapanınca [onResult] çağrılır; sonuç ViewModel'de gerçek izin durumundan okunur. */
@Composable
fun rememberPermissionsLauncher(
    onResult: () -> Unit,
): ManagedActivityResultLauncher<Array<String>, Map<String, Boolean>> =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { onResult() }
