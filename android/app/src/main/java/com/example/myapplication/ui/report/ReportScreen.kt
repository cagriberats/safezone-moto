package com.example.myapplication.ui.report

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.myapplication.R
import com.example.myapplication.data.model.HazardType
import com.example.myapplication.ui.AppViewModelProvider
import com.example.myapplication.ui.components.LOCATION_PERMISSIONS
import com.example.myapplication.ui.components.SafeZoneTopBar
import com.example.myapplication.ui.components.message
import com.example.myapplication.ui.components.rememberLocationPermissionLauncher
import com.example.myapplication.ui.components.label
import com.example.myapplication.ui.theme.SzAmber
import com.example.myapplication.ui.theme.SzRed

@Composable
fun ReportScreen(
    onBack: () -> Unit,
    viewModel: ReportViewModel = viewModel(factory = AppViewModelProvider.Factory),
) {
    val location by viewModel.location.collectAsStateWithLifecycle()
    val permissionLauncher = rememberLocationPermissionLauncher { viewModel.onPermissionChanged() }
    LifecycleResumeEffect(Unit) {
        viewModel.onPermissionChanged()
        onPauseOrDispose { }
    }
    val sendState = viewModel.sendState
    val inRegion = location?.let(viewModel.region::contains)

    Scaffold(topBar = { SafeZoneTopBar(stringResource(R.string.report_title), onBack) }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.report_choose_type), style = MaterialTheme.typography.titleMedium)

            HazardType.entries.forEach { type ->
                HazardTypeButton(
                    type = type,
                    selected = viewModel.selectedType == type,
                    onClick = { viewModel.selectType(type) },
                )
            }

            val secondary = MaterialTheme.colorScheme.onSurfaceVariant
            when {
                !viewModel.hasLocationPermission -> {
                    Text(stringResource(R.string.report_no_permission), color = SzRed)
                    TextButton(onClick = { permissionLauncher.launch(LOCATION_PERMISSIONS) }) {
                        Text(stringResource(R.string.map_permission_grant))
                    }
                }
                location == null -> Text(stringResource(R.string.report_location_waiting), color = secondary)
                inRegion == false -> Text(
                    stringResource(R.string.region_outside_no_report, viewModel.region.name),
                    color = SzAmber,
                )
                else -> Text(stringResource(R.string.report_location_ok), color = secondary)
            }

            Button(
                onClick = viewModel::send,
                enabled = viewModel.selectedType != null && inRegion == true && sendState != ReportSendState.Sending,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp),
            ) {
                Text(
                    stringResource(
                        if (sendState == ReportSendState.Sending) R.string.report_sending else R.string.report_send,
                    ),
                )
            }

            when (sendState) {
                is ReportSendState.Sent -> Text(
                    stringResource(R.string.report_saved, sendState.type.label(), sendState.id),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.titleMedium,
                )
                is ReportSendState.Failed -> Text(
                    sendState.error.message(),
                    color = SzRed,
                    style = MaterialTheme.typography.titleMedium,
                )
                else -> Unit
            }

            Text(
                stringResource(R.string.report_server_note),
                style = MaterialTheme.typography.bodyMedium,
                color = secondary,
            )
        }
    }
}

@Composable
private fun HazardTypeButton(type: HazardType, selected: Boolean, onClick: () -> Unit) {
    val modifier = Modifier
        .fillMaxWidth()
        .height(60.dp)
    if (selected) {
        val critical = type == HazardType.POTHOLE
        Button(
            onClick = onClick,
            modifier = modifier,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (critical) SzRed else MaterialTheme.colorScheme.primary,
                contentColor = if (critical) Color.White else Color.Black,
            ),
        ) { Text("✓ " + type.label()) }
    } else {
        OutlinedButton(onClick = onClick, modifier = modifier) { Text(type.label()) }
    }
}
