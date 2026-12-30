package com.example.myapplication.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.myapplication.R
import com.example.myapplication.data.remote.ApiError
import com.example.myapplication.data.repository.ApiStatus
import com.example.myapplication.ui.AppViewModelProvider
import com.example.myapplication.ui.components.LOCATION_PERMISSIONS
import com.example.myapplication.ui.components.SafeZoneTopBar
import com.example.myapplication.ui.components.rememberLocationPermissionLauncher
import com.example.myapplication.ui.components.StatusRow
import com.example.myapplication.ui.components.color
import com.example.myapplication.ui.components.label
import com.example.myapplication.ui.components.message
import com.example.myapplication.ui.theme.SzAmber
import com.example.myapplication.ui.theme.SzGreen
import com.example.myapplication.ui.theme.SzRed
import com.example.myapplication.ui.theme.SzTextSecondary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = viewModel(factory = AppViewModelProvider.Factory),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    val permissionLauncher = rememberLocationPermissionLauncher { viewModel.refreshPermissions() }

    LifecycleResumeEffect(Unit) {
        viewModel.refreshPermissions()
        viewModel.checkServer() // ekran her açıldığında sunucuyu bir kez dene
        onPauseOrDispose { }
    }

    Scaffold(topBar = { SafeZoneTopBar(stringResource(R.string.settings_title), onBack) }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Section(stringResource(R.string.settings_bluetooth)) {
                StatusRow(
                    stringResource(R.string.settings_device),
                    state.deviceName ?: stringResource(R.string.not_defined),
                    SzTextSecondary,
                )
                StatusRow(
                    stringResource(R.string.settings_connection),
                    state.sensorStatus.label(),
                    state.sensorStatus.color(),
                )
                PermissionRow(stringResource(R.string.settings_bt_permission), state.bluetoothPermission)
            }

            Section(stringResource(R.string.settings_gps)) {
                PermissionRow(stringResource(R.string.settings_location_permission), state.locationPermission)
                if (!state.locationPermission) {
                    OutlinedButton(
                        onClick = { permissionLauncher.launch(LOCATION_PERMISSIONS) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.settings_grant_location)) }
                }
                StatusRow(
                    stringResource(R.string.settings_connection),
                    state.gpsStatus.label(),
                    state.gpsStatus.color(),
                )
            }

            Section(stringResource(R.string.settings_server)) {
                StatusRow(
                    stringResource(R.string.settings_server_url),
                    state.serverAddress ?: stringResource(R.string.not_defined),
                    SzTextSecondary,
                )
                Text(
                    stringResource(
                        if (state.isEmulator) R.string.settings_server_target_emulator else R.string.settings_server_target_device,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = SzTextSecondary,
                )
                val status = state.serverStatus
                StatusRow(
                    stringResource(R.string.settings_connection),
                    if (state.isCheckingServer) stringResource(R.string.settings_server_checking) else status.label(),
                    if (state.isCheckingServer) SzAmber else status.color(),
                )
                when (status) {
                    is ApiStatus.Connected -> {
                        StatusRow(
                            stringResource(R.string.settings_server_last_ok),
                            formatTime(status.atMillis),
                            SzTextSecondary,
                        )
                        status.health?.let { health ->
                            Text(
                                stringResource(
                                    R.string.settings_server_health,
                                    stringResource(if (health.modelLoaded) R.string.settings_model_loaded else R.string.settings_model_missing),
                                    health.database,
                                    health.region ?: "-",
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (health.ok) SzTextSecondary else SzAmber,
                            )
                        }
                    }
                    is ApiStatus.Failed -> Text(
                        status.error.message(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = SzRed,
                    )
                    ApiStatus.NotConfigured -> Text(
                        ApiError.NotConfigured.message(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = SzRed,
                    )
                    ApiStatus.Unknown -> Unit
                }
                if (status != ApiStatus.NotConfigured) {
                    OutlinedButton(
                        onClick = viewModel::checkServer,
                        enabled = !state.isCheckingServer,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.settings_server_check)) }
                }
            }

            Text(
                stringResource(R.string.settings_note),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
private fun PermissionRow(label: String, granted: Boolean) {
    StatusRow(
        label = label,
        value = stringResource(if (granted) R.string.settings_permission_granted else R.string.settings_permission_denied),
        color = if (granted) SzGreen else SzRed,
    )
}

private fun formatTime(millis: Long): String =
    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(millis))
