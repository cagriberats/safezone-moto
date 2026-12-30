package com.example.myapplication

import android.app.Application
import com.example.myapplication.di.AppContainer
import org.maplibre.android.MapLibre

class SafeZoneApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // MapLibre, MapView oluşturulmadan önce bir kez başlatılmalı. API anahtarı gerekmez.
        MapLibre.getInstance(this)
        container = AppContainer(this)
    }
}
