package com.example.myapplication.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.myapplication.SafeZoneApp
import com.example.myapplication.ui.components.MarkBanner
import com.example.myapplication.ui.home.HomeScreen
import com.example.myapplication.ui.map.MapScreen
import com.example.myapplication.ui.report.ReportScreen
import com.example.myapplication.ui.sensor.SensorScreen
import com.example.myapplication.ui.settings.SettingsScreen

/** Ana ekran merkezli navigasyon: diğer ekranlar Ana ekrandan açılır, geri ile dönülür. */
@Composable
fun SafeZoneNavHost() {
    val navController = rememberNavController()
    // Hızlı çift dokunuşta Ana ekranın da kapanıp boş ekran kalmasını önler.
    val back: () -> Unit = {
        if (navController.previousBackStackEntry != null) navController.popBackStack()
    }

    val rideMarks = (LocalContext.current.applicationContext as SafeZoneApp).container.rideMarks
    val marks by rideMarks.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(rideMarks) {
        rideMarks.setAppVisible(true)
        onPauseOrDispose { rideMarks.setAppVisible(false) }
    }

    Box {
        NavHost(navController = navController, startDestination = Routes.HOME) {
            composable(Routes.HOME) {
                HomeScreen(
                    onOpenMap = { navController.navigate(Routes.MAP) },
                    onOpenReport = { navController.navigate(Routes.REPORT) },
                    onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                    onOpenSensor = { navController.navigate(Routes.SENSOR) },
                )
            }
            composable(Routes.MAP) { MapScreen(onBack = back) }
            composable(Routes.REPORT) { ReportScreen(onBack = back) }
            composable(Routes.SETTINGS) { SettingsScreen(onBack = back) }
            composable(Routes.SENSOR) { SensorScreen(onBack = back) }
        }
        MarkBanner(marks.lastEvent, Modifier.align(Alignment.TopCenter))
    }
}
