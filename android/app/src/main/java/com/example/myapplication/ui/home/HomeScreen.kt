package com.example.myapplication.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.myapplication.R
import com.example.myapplication.data.model.RoadCondition
import com.example.myapplication.ui.AppViewModelProvider
import com.example.myapplication.ui.components.MarkQuestionDialog
import com.example.myapplication.ui.components.RIDE_PERMISSIONS
import com.example.myapplication.ui.components.SpeedDisplay
import com.example.myapplication.ui.components.rememberPermissionsLauncher
import com.example.myapplication.ui.components.StatusRow
import com.example.myapplication.ui.components.color
import com.example.myapplication.ui.components.label
import com.example.myapplication.ui.components.message
import com.example.myapplication.ui.theme.SzRed

@Composable
fun HomeScreen(
    onOpenMap: () -> Unit,
    onOpenReport: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSensor: () -> Unit,
    viewModel: HomeViewModel = viewModel(factory = AppViewModelProvider.Factory),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    // İzin reddedilse de sürüş başlar; GPS/ESP32 durumu "İzin yok" olur, hız/sensör verisi gösterilmez.
    val permissionLauncher = rememberPermissionsLauncher { viewModel.toggleRide() }

    val marks by viewModel.rideMarks.state.collectAsStateWithLifecycle()
    val voice by viewModel.rideMarks.voiceStatus.collectAsStateWithLifecycle()
    // Mikrofon izni bir kez istenir; reddedilirse her sürüşte tekrar sorulmaz.
    var askedMicrophone by rememberSaveable { mutableStateOf(false) }

    marks.question?.let { mark ->
        MarkQuestionDialog(
            mark = mark,
            remaining = marks.marks.size,
            sending = marks.sending,
            error = marks.error?.message(),
            onAnswer = { viewModel.rideMarks.answer(mark, it) },
            onPostpone = viewModel.rideMarks::postpone,
        )
    }

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Logo()

            SpeedDisplay(speedKmh = state.speedKmh, isDemo = false)

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    StatusRow(
                        label = stringResource(R.string.home_gps),
                        value = state.gpsStatus.label(),
                        color = state.gpsStatus.color(),
                    )
                    StatusRow(
                        label = stringResource(R.string.home_esp32),
                        value = state.sensorStatus.label(),
                        color = state.sensorStatus.color(),
                        modifier = Modifier.clickable(onClick = onOpenSensor),
                    )
                    StatusRow(
                        label = stringResource(R.string.home_road_analysis),
                        value = state.roadCondition.label() +
                            if (state.isRoadDemo) " (${stringResource(R.string.demo)})"
                            else if (state.roadCondition != RoadCondition.IDLE) " (${stringResource(R.string.experimental)})" else "",
                        color = state.roadCondition.color(),
                    )
                    StatusRow(
                        label = stringResource(R.string.home_voice),
                        value = voice.label(),
                        color = voice.color(),
                    )
                    if (marks.riding || marks.marks.isNotEmpty()) { // sürüşte hep görünür: ilk işarette butonlar kaymasın
                        StatusRow(
                            label = stringResource(R.string.home_marks),
                            value = marks.marks.size.toString(),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }

            // Çukur uyarısı harita önizlemesiyle aynı yeri kullanır: uyarı çıkınca
            // butonlar kaymaz, sürücü "Durdur" yerine yanlış yere basmaz.
            if (state.roadCondition == RoadCondition.POTHOLE) {
                HazardAlert(isDemo = state.isRoadDemo, onClick = onOpenSensor)
            } else {
                MapPreview(onClick = onOpenMap)
            }

            RideButton(
                isRiding = state.isRiding,
                onClick = {
                    val ready = viewModel.hasRidePermissions() &&
                        (viewModel.hasMicrophonePermission() || askedMicrophone)
                    if (state.isRiding || ready) {
                        viewModel.toggleRide()
                    } else {
                        askedMicrophone = true
                        permissionLauncher.launch(RIDE_PERMISSIONS)
                    }
                },
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NavButton(stringResource(R.string.home_map), onOpenMap, Modifier.weight(1f))
                NavButton(stringResource(R.string.home_report), onOpenReport, Modifier.weight(1f))
                NavButton(stringResource(R.string.home_sensor), onOpenSensor, Modifier.weight(1f))
                NavButton(stringResource(R.string.home_settings), onOpenSettings, Modifier.weight(1f))
            }

            Text(
                text = stringResource(R.string.home_demo_note),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private val PREVIEW_HEIGHT = 140.dp

@Composable
private fun Logo() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("SafeZone", fontSize = 28.sp, fontWeight = FontWeight.Black)
        Text(
            " Moto",
            fontSize = 28.sp,
            fontWeight = FontWeight.Black,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun HazardAlert(isDemo: Boolean, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .height(PREVIEW_HEIGHT)
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = SzRed, contentColor = Color.White),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = stringResource(R.string.home_alert_pothole) +
                    " (${stringResource(if (isDemo) R.string.demo else R.string.experimental)})",
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

@Composable
private fun MapPreview(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(PREVIEW_HEIGHT)
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.home_map_preview),
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun RideButton(isRiding: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .height(72.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (isRiding) SzRed else MaterialTheme.colorScheme.primary,
            contentColor = if (isRiding) Color.White else Color.Black,
        ),
    ) {
        Text(
            text = stringResource(if (isRiding) R.string.home_stop_ride else R.string.home_start_ride),
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun NavButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.height(56.dp),
        // Dar telefonlarda (360 dp) varsayılan 24 dp iç boşluk yazıyı kesiyordu.
        contentPadding = PaddingValues(horizontal = 4.dp),
    ) {
        Text(text, maxLines = 1)
    }
}
