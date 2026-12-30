package com.example.myapplication.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Uygulama her zaman koyu temada çalışır (sürüş sırasında göz yormaması için). */
private val SafeZoneColors = darkColorScheme(
    primary = SzGreen,
    onPrimary = Color.Black,
    secondary = SzGreenDark,
    onSecondary = Color.White,
    error = SzRed,
    onError = Color.White,
    background = SzBlack,
    onBackground = SzTextPrimary,
    surface = SzAnthracite,
    onSurface = SzTextPrimary,
    surfaceVariant = SzAnthraciteLight,
    onSurfaceVariant = SzTextSecondary,
    outline = SzAnthraciteLight,
)

@Composable
fun SafeZoneTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SafeZoneColors,
        typography = Typography,
        content = content,
    )
}
