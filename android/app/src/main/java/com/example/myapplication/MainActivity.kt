package com.example.myapplication

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.myapplication.ui.navigation.SafeZoneNavHost
import com.example.myapplication.ui.theme.SafeZoneTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Uygulama hep koyu temada: sistem açık temada olsa da durum çubuğu ikonları beyaz kalsın.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            SafeZoneTheme {
                RequestLocalNetworkPermission()
                KeepScreenOnWhileRiding()
                SafeZoneNavHost()
            }
        }
    }
}

/**
 * Sürüş, rota takibi ya da sensör bağlantısı varken ekran kapanmaz. Arka plan servisi yok:
 * ekran kapanırsa konum ve Bluetooth akışı durabilir.
 */
@Composable
private fun KeepScreenOnWhileRiding() {
    val container = (LocalContext.current.applicationContext as SafeZoneApp).container
    val analysis by container.roadAnalysisRepository.state.collectAsStateWithLifecycle()
    val navigation by container.routeNavigator.state.collectAsStateWithLifecycle()
    val sensor by container.sensorRepository.stream.collectAsStateWithLifecycle()
    val keepOn = analysis.running || navigation.active || sensor.active
    val view = LocalView.current
    DisposableEffect(view, keepOn) {
        view.keepScreenOn = keepOn
        onDispose { view.keepScreenOn = false }
    }
}

/**
 * Android 17 (API 37) ve sonrası: yerel ağdaki bir bilgisayara (emülatörde 10.0.2.2, telefonda aynı
 * Wi-Fi'daki PC; FastAPI ve sensör PC köprüsü) bağlanmak için ACCESS_LOCAL_NETWORK izni gerekir.
 * İzin yoksa sistem bağlantıyı sessizce düşürür ve uygulama sadece "zaman aşımı" görür.
 */
@Composable
private fun RequestLocalNetworkPermission() {
    if (Build.VERSION.SDK_INT < 37) return
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        Log.i("SafeZoneApi", "Yerel ağ izni: ${if (granted) "verildi" else "reddedildi"}")
    }
    LaunchedEffect(Unit) {
        val permission = Manifest.permission.ACCESS_LOCAL_NETWORK
        if (context.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            launcher.launch(permission)
        }
    }
}
