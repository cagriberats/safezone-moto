package com.example.myapplication.ui

import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.myapplication.SafeZoneApp
import com.example.myapplication.ui.home.HomeViewModel
import com.example.myapplication.ui.map.MapViewModel
import com.example.myapplication.ui.report.ReportViewModel
import com.example.myapplication.ui.sensor.SensorViewModel
import com.example.myapplication.ui.settings.SettingsViewModel

/** Tüm ViewModel'leri AppContainer'daki repository'lerle oluşturur. */
object AppViewModelProvider {
    val Factory = viewModelFactory {
        initializer {
            val c = container()
            HomeViewModel(
                c.locationRepository,
                c.sensorRepository,
                c.roadAnalysisRepository,
                c.rideMarks,
                c.permissionStatusProvider,
            )
        }
        initializer {
            val c = container()
            MapViewModel(
                c.locationRepository,
                c.hazardRepository,
                c.permissionStatusProvider,
                c.routeNavigator,
                c.rideMarks,
                c.serviceRegion,
            )
        }
        initializer {
            val c = container()
            ReportViewModel(c.hazardRepository, c.locationRepository, c.permissionStatusProvider, c.serviceRegion)
        }
        initializer {
            val c = container()
            SettingsViewModel(
                c.sensorRepository,
                c.locationRepository,
                c.hazardRepository,
                c.permissionStatusProvider,
            )
        }
        initializer {
            val c = container()
            SensorViewModel(c.sensorRepository, c.roadAnalysisRepository, c.permissionStatusProvider)
        }
    }
}

private fun CreationExtras.container() = (this[APPLICATION_KEY] as SafeZoneApp).container
