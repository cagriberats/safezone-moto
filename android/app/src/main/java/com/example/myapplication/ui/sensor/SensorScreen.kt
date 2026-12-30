package com.example.myapplication.ui.sensor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.myapplication.R
import com.example.myapplication.data.prediction.AutoRecordSkip
import com.example.myapplication.data.prediction.BoardAxis
import com.example.myapplication.data.repository.AnalysisBlock
import com.example.myapplication.data.repository.AutoRecordOutcome
import com.example.myapplication.data.repository.CalibrationState
import com.example.myapplication.data.sensor.LinkPhase
import com.example.myapplication.data.sensor.SensorLinkError
import com.example.myapplication.data.sensor.SensorSource
import com.example.myapplication.ui.AppViewModelProvider
import com.example.myapplication.ui.components.BLUETOOTH_PERMISSIONS
import com.example.myapplication.ui.components.SafeZoneTopBar
import com.example.myapplication.ui.components.StatusRow
import com.example.myapplication.ui.components.message
import com.example.myapplication.ui.components.rememberPermissionsLauncher
import com.example.myapplication.ui.theme.SzAmber
import com.example.myapplication.ui.theme.SzGreen
import com.example.myapplication.ui.theme.SzRed
import com.example.myapplication.ui.theme.SzTextSecondary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SensorScreen(
    onBack: () -> Unit,
    viewModel: SensorViewModel = viewModel(factory = AppViewModelProvider.Factory),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val btLauncher = rememberPermissionsLauncher { viewModel.refreshPermissions() }

    LifecycleResumeEffect(Unit) {
        viewModel.refreshPermissions()
        onPauseOrDispose { }
    }

    Scaffold(topBar = { SafeZoneTopBar(stringResource(R.string.sensor_title), onBack) }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ConnectionSection(
                state = state,
                onSelectSource = viewModel::selectSource,
                onConnect = viewModel::connect,
                onDisconnect = viewModel::disconnect,
                onGrantBluetooth = { btLauncher.launch(BLUETOOTH_PERMISSIONS) },
            )
            LiveSection(state)
            AnalysisSection(
                state = state,
                onForwardAxis = viewModel::setForwardAxis,
                onRecalibrate = viewModel::recalibrate,
                onAutoRecord = viewModel::setAutoRecord,
            )
        }
    }
}

@Composable
private fun ConnectionSection(
    state: SensorUiState,
    onSelectSource: (SensorSource) -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onGrantBluetooth: () -> Unit,
) {
    val stream = state.stream
    Section(stringResource(R.string.sensor_section_connection)) {
        if (state.sources.size > 1) {
            Text(stringResource(R.string.sensor_source), color = SzTextSecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                state.sources.forEach { source ->
                    FilterChip(
                        selected = source == state.selectedSource,
                        onClick = { onSelectSource(source) },
                        label = { Text(source.label()) },
                    )
                }
            }
            if (state.selectedSource == SensorSource.PC_BRIDGE) {
                Text(
                    stringResource(R.string.sensor_source_bridge_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = SzAmber,
                )
            }
        }

        val (phaseText, phaseColor) = when {
            !stream.active -> stringResource(R.string.sensor_phase_idle) to SzTextSecondary
            stream.phase == LinkPhase.CONNECTED -> stringResource(R.string.sensor_phase_connected) to SzGreen
            stream.phase == LinkPhase.CONNECTING -> stringResource(R.string.sensor_phase_connecting) to SzAmber
            stream.phase == LinkPhase.SCANNING -> stringResource(R.string.sensor_phase_scanning) to SzAmber
            stream.retryInSeconds != null -> stringResource(R.string.sensor_phase_waiting, stream.retryInSeconds) to SzAmber
            else -> stringResource(R.string.sensor_phase_idle) to SzRed
        }
        StatusRow(stringResource(R.string.sensor_phase), phaseText, phaseColor)
        stream.error?.let { Text(it.message(), color = SzRed, style = MaterialTheme.typography.bodyMedium) }
        if (stream.active && stream.note != null && stream.error == null) {
            Text(stream.note, color = SzAmber, style = MaterialTheme.typography.bodyMedium)
        }

        if (stream.deviceName != null) StatusRow(stringResource(R.string.sensor_device), stream.deviceName, SzTextSecondary)
        stream.info?.let { StatusRow(stringResource(R.string.sensor_firmware), it.firmware, SzTextSecondary) }

        val needsBtPermission = state.selectedSource == SensorSource.BLUETOOTH && !state.bluetoothPermission
        if (needsBtPermission) {
            OutlinedButton(onClick = onGrantBluetooth, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.sensor_grant_bluetooth))
            }
        }
        if (stream.active) {
            OutlinedButton(onClick = onDisconnect, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.sensor_disconnect))
            }
        } else {
            Button(onClick = onConnect, modifier = Modifier.fillMaxWidth(), enabled = !needsBtPermission) {
                Text(stringResource(R.string.sensor_connect))
            }
        }
    }
}

@Composable
private fun LiveSection(state: SensorUiState) {
    val stream = state.stream
    val sample = stream.latest
    Section(stringResource(R.string.sensor_section_live)) {
        if (sample == null) {
            Text(stringResource(R.string.sensor_no_data), color = SzTextSecondary)
            return@Section
        }
        val ageS = (state.nowMillis - sample.receivedAtMillis).coerceAtLeast(0) / 1000.0
        val stale = ageS > 1.0
        stream.rateHz?.let { rate ->
            StatusRow(
                stringResource(R.string.sensor_rate),
                stringResource(R.string.sensor_rate_value, rate, stream.info?.rateHz ?: 0),
                if (stream.info != null && rate < stream.info.rateHz * 0.8) SzAmber else SzGreen,
            )
        }
        val total = stream.received + stream.lost
        val lostPct = if (total > 0) stream.lost * 100.0 / total else 0.0
        StatusRow(
            stringResource(R.string.sensor_packets),
            stringResource(R.string.sensor_packets_value, stream.received, stream.lost, lostPct),
            if (lostPct > 5) SzAmber else SzTextSecondary,
        )
        StatusRow(
            stringResource(R.string.sensor_last_packet),
            stringResource(R.string.sensor_last_packet_value, ageS),
            if (stale) SzRed else SzTextSecondary,
        )

        Text(stringResource(R.string.sensor_accel), fontWeight = FontWeight.Bold)
        Text(
            stringResource(R.string.sensor_xyz, sample.axG, sample.ayG, sample.azG),
            fontFamily = FontFamily.Monospace,
            color = if (stale) SzTextSecondary else Color.Unspecified,
        )
        Text(stringResource(R.string.sensor_gyro), fontWeight = FontWeight.Bold)
        Text(
            stringResource(R.string.sensor_xyz_gyro, sample.gxDps, sample.gyDps, sample.gzDps),
            fontFamily = FontFamily.Monospace,
            color = if (stale) SzTextSecondary else Color.Unspecified,
        )
        StatusRow(
            stringResource(R.string.sensor_accel_mag),
            stringResource(R.string.sensor_accel_mag_value, sample.accelMagnitudeG),
            SzTextSecondary,
        )
        AccelChart(state.accelHistory)
        Text(stringResource(R.string.sensor_chart_caption), style = MaterialTheme.typography.bodySmall, color = SzTextSecondary)
    }
}

/** Toplam ivme çizgisi. Ölçek: en az 0.5–1.5 g, veri dışına çıkarsa genişler. 1 g referans çizgisi kesikli değil, soluk. */
@Composable
private fun AccelChart(values: List<Float>) {
    val lineColor = MaterialTheme.colorScheme.primary
    val gridColor = SzTextSecondary.copy(alpha = 0.4f)
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(100.dp),
    ) {
        if (values.size < 2) return@Canvas
        val lo = minOf(0.5f, values.min())
        val hi = maxOf(1.5f, values.max())
        fun y(v: Float) = size.height * (1f - (v - lo) / (hi - lo))
        drawLine(gridColor, Offset(0f, y(1f)), Offset(size.width, y(1f)), strokeWidth = 1.dp.toPx())
        val stepX = size.width / (HISTORY_POINTS - 1)
        val startX = size.width - (values.size - 1) * stepX
        val path = Path()
        values.forEachIndexed { i, v ->
            val x = startX + i * stepX
            if (i == 0) path.moveTo(x, y(v)) else path.lineTo(x, y(v))
        }
        drawPath(path, lineColor, style = Stroke(width = 2.dp.toPx()))
    }
}

private const val HISTORY_POINTS = 100

@Composable
private fun AnalysisSection(
    state: SensorUiState,
    onForwardAxis: (BoardAxis) -> Unit,
    onRecalibrate: () -> Unit,
    onAutoRecord: (Boolean) -> Unit,
) {
    val a = state.analysis
    Section(stringResource(R.string.analysis_section)) {
        Text(stringResource(R.string.analysis_note), style = MaterialTheme.typography.bodySmall, color = SzAmber)

        val (calText, calColor) = when (a.calibration) {
            CalibrationState.NEEDS_FORWARD_AXIS -> stringResource(R.string.analysis_cal_needs_axis) to SzAmber
            CalibrationState.WAITING_FOR_STILLNESS -> stringResource(R.string.analysis_cal_waiting) to SzAmber
            CalibrationState.INVALID_FORWARD_AXIS -> stringResource(R.string.analysis_cal_invalid) to SzRed
            CalibrationState.READY -> stringResource(R.string.analysis_cal_ready) to SzGreen
        }
        StatusRow(stringResource(R.string.analysis_calibration), calText, calColor)

        Text(stringResource(R.string.analysis_forward_axis), fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.analysis_forward_hint), style = MaterialTheme.typography.bodySmall, color = SzTextSecondary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BoardAxis.entries.forEach { axis ->
                FilterChip(
                    selected = a.forwardAxis == axis,
                    onClick = { onForwardAxis(axis) },
                    label = { Text(axis.label()) },
                )
            }
        }
        a.up?.let { up ->
            StatusRow(
                stringResource(R.string.analysis_up),
                String.format(Locale.US, "%+.2f, %+.2f, %+.2f", up.x, up.y, up.z),
                SzTextSecondary,
            )
        }
        a.gyroBiasDps?.let { b ->
            StatusRow(
                stringResource(R.string.analysis_gyro_bias),
                String.format(Locale.US, "%+.2f, %+.2f, %+.2f °/sn", b.x, b.y, b.z),
                SzTextSecondary,
            )
        }
        OutlinedButton(onClick = onRecalibrate, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.analysis_recalibrate))
        }
        Text(stringResource(R.string.analysis_recalibrate_hint), style = MaterialTheme.typography.bodySmall, color = SzTextSecondary)

        // --- Tahmin ---
        val result = a.lastResult
        if (result != null) {
            val text = if (result.isAnomaly) {
                stringResource(R.string.analysis_result_anomaly, result.confidencePct)
            } else {
                stringResource(R.string.analysis_result_normal, result.confidencePct)
            }
            StatusRow(stringResource(R.string.analysis_status), text, if (result.isAnomaly) SzRed else SzGreen)
            Text(
                stringResource(R.string.analysis_result_meta, formatTime(result.atMillis), result.speedKmh),
                style = MaterialTheme.typography.bodySmall,
                color = SzTextSecondary,
            )
        } else {
            StatusRow(stringResource(R.string.analysis_status), a.block.label(), SzTextSecondary)
        }
        if (a.running && result != null && a.block != null) {
            Text(a.block.label(), style = MaterialTheme.typography.bodySmall, color = SzAmber)
        }
        if (a.running && a.calibration == CalibrationState.READY) {
            Text(stringResource(R.string.analysis_window, a.windowFill), style = MaterialTheme.typography.bodySmall, color = SzTextSecondary)
        }
        a.lastError?.let {
            Text(stringResource(R.string.analysis_error, it.message()), color = SzRed, style = MaterialTheme.typography.bodyMedium)
        }
        Text(
            stringResource(R.string.analysis_counts, a.predictions, a.anomalies, a.autoRecords),
            style = MaterialTheme.typography.bodySmall,
            color = SzTextSecondary,
        )

        // --- Otomatik kayıt ---
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.analysis_auto_record), modifier = Modifier.weight(1f))
            Switch(checked = a.autoRecordEnabled, onCheckedChange = onAutoRecord)
        }
        Text(stringResource(R.string.analysis_auto_record_rules), style = MaterialTheme.typography.bodySmall, color = SzTextSecondary)
        a.lastAutoRecord?.let { outcome ->
            val (text, color) = when (outcome) {
                is AutoRecordOutcome.Created ->
                    stringResource(R.string.auto_created, outcome.hazardId, formatTime(outcome.atMillis)) to SzGreen
                is AutoRecordOutcome.Failed -> stringResource(R.string.auto_failed, outcome.error.message()) to SzRed
                is AutoRecordOutcome.Skipped -> outcome.reason.label() to SzTextSecondary
            }
            Text(text, color = color, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun SensorSource.label(): String = stringResource(
    when (this) {
        SensorSource.BLUETOOTH -> R.string.sensor_source_bluetooth
        SensorSource.PC_BRIDGE -> R.string.sensor_source_bridge
    },
)

private fun BoardAxis.label(): String = when (this) {
    BoardAxis.POS_X -> "+X"
    BoardAxis.NEG_X -> "−X"
    BoardAxis.POS_Y -> "+Y"
    BoardAxis.NEG_Y -> "−Y"
    BoardAxis.POS_Z -> "+Z"
    BoardAxis.NEG_Z -> "−Z"
}

@Composable
private fun AnalysisBlock?.label(): String = stringResource(
    when (this) {
        null, AnalysisBlock.NO_SENSOR_DATA -> R.string.analysis_block_no_data
        AnalysisBlock.NOT_RUNNING -> R.string.analysis_block_not_running
        AnalysisBlock.CALIBRATING -> R.string.analysis_block_calibrating
        AnalysisBlock.NO_GPS_SPEED -> R.string.analysis_block_no_speed
        AnalysisBlock.SERVER_NOT_CONFIGURED -> R.string.analysis_block_no_server
    },
)

@Composable
private fun AutoRecordSkip.label(): String = stringResource(
    when (this) {
        AutoRecordSkip.LOW_CONFIDENCE -> R.string.auto_skip_low_confidence
        AutoRecordSkip.TOO_SLOW -> R.string.auto_skip_too_slow
        AutoRecordSkip.NO_LOCATION -> R.string.auto_skip_no_location
        AutoRecordSkip.STALE_LOCATION -> R.string.auto_skip_stale_location
        AutoRecordSkip.OUTSIDE_REGION -> R.string.auto_skip_outside_region
        AutoRecordSkip.COOLDOWN -> R.string.auto_skip_cooldown
        AutoRecordSkip.TOO_CLOSE -> R.string.auto_skip_too_close
    },
)

@Composable
fun SensorLinkError.message(): String = when (this) {
    SensorLinkError.BluetoothUnavailable -> stringResource(R.string.sensor_error_bt_unavailable)
    SensorLinkError.NoPermission -> stringResource(R.string.sensor_error_no_permission)
    SensorLinkError.BluetoothOff -> stringResource(R.string.sensor_error_bt_off)
    SensorLinkError.DeviceNotFound -> stringResource(R.string.sensor_error_not_found)
    is SensorLinkError.ConnectFailed -> stringResource(R.string.sensor_error_connect_failed, code)
    SensorLinkError.LegacyFirmware -> stringResource(R.string.sensor_error_legacy)
    SensorLinkError.MissingService -> stringResource(R.string.sensor_error_missing_service)
    SensorLinkError.InfoUnreadable -> stringResource(R.string.sensor_error_info)
    SensorLinkError.UnsupportedProtocol -> stringResource(R.string.sensor_error_protocol)
    SensorLinkError.MpuNotReady -> stringResource(R.string.sensor_error_mpu)
    SensorLinkError.ConnectionLost -> stringResource(R.string.sensor_error_lost)
    SensorLinkError.NoData -> stringResource(R.string.sensor_error_no_data)
    SensorLinkError.BridgeUnreachable -> stringResource(R.string.sensor_error_bridge_unreachable)
    is SensorLinkError.BridgeWaitingForDevice -> stringResource(R.string.sensor_error_bridge_waiting, detail ?: "-")
}

private fun formatTime(millis: Long): String = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(millis))
