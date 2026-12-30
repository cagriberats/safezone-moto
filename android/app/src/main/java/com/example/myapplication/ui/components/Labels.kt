package com.example.myapplication.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import com.example.myapplication.R
import com.example.myapplication.data.model.ConnectionStatus
import com.example.myapplication.data.model.HazardSource
import com.example.myapplication.data.model.HazardType
import com.example.myapplication.data.model.RoadCondition
import com.example.myapplication.data.remote.ApiError
import com.example.myapplication.data.repository.ApiStatus
import com.example.myapplication.ui.theme.SzAmber
import com.example.myapplication.ui.theme.SzGreen
import com.example.myapplication.ui.theme.SzRed
import com.example.myapplication.ui.theme.SzTextSecondary

@Composable
fun ConnectionStatus.label(): String = stringResource(
    when (this) {
        ConnectionStatus.DISCONNECTED -> R.string.status_disconnected
        ConnectionStatus.NO_PERMISSION -> R.string.status_no_permission
        ConnectionStatus.SEARCHING -> R.string.status_searching
        ConnectionStatus.CONNECTED -> R.string.status_connected
        ConnectionStatus.DEMO -> R.string.status_demo
    }
)

fun ConnectionStatus.color(): Color = when (this) {
    ConnectionStatus.DISCONNECTED -> SzTextSecondary
    ConnectionStatus.NO_PERMISSION -> SzRed
    ConnectionStatus.SEARCHING -> SzAmber
    ConnectionStatus.CONNECTED -> SzGreen
    ConnectionStatus.DEMO -> SzAmber
}

@Composable
fun RoadCondition.label(): String = stringResource(
    when (this) {
        RoadCondition.IDLE -> R.string.road_idle
        RoadCondition.NORMAL -> R.string.road_normal
        RoadCondition.ROUGH -> R.string.road_rough
        RoadCondition.POTHOLE -> R.string.road_pothole
    }
)

fun RoadCondition.color(): Color = when (this) {
    RoadCondition.IDLE -> SzTextSecondary
    RoadCondition.NORMAL -> SzGreen
    RoadCondition.ROUGH -> SzAmber
    RoadCondition.POTHOLE -> SzRed
}

@Composable
fun HazardType.label(): String = stringResource(
    when (this) {
        HazardType.POTHOLE -> R.string.hazard_pothole
        HazardType.ROUGH_ROAD -> R.string.hazard_rough_road
        HazardType.OTHER -> R.string.hazard_other
    }
)

@Composable
fun HazardSource.label(): String = stringResource(
    when (this) {
        HazardSource.USER_REPORT -> R.string.source_user_report
        HazardSource.MODEL_DETECTION -> R.string.source_model
        HazardSource.TEST -> R.string.source_test
    }
)

fun HazardType.color(): Color = when (this) {
    HazardType.POTHOLE -> SzRed
    HazardType.ROUGH_ROAD, HazardType.OTHER -> SzAmber
}

/** Hata türünü kullanıcının anlayacağı cümleye çevirir. */
@Composable
fun ApiError.message(): String = when (this) {
    ApiError.NotConfigured -> stringResource(R.string.api_error_not_configured)
    ApiError.Timeout -> stringResource(R.string.api_error_timeout)
    ApiError.Unreachable -> stringResource(R.string.api_error_unreachable)
    ApiError.CleartextBlocked -> stringResource(R.string.api_error_cleartext)
    is ApiError.Http -> if (code == 422) {
        stringResource(R.string.api_error_rejected)
    } else {
        stringResource(R.string.api_error_http, code)
    }
    ApiError.InvalidResponse -> stringResource(R.string.api_error_invalid_response)
    ApiError.Unexpected -> stringResource(R.string.api_error_unexpected)
}

@Composable
fun ApiStatus.label(): String = when (this) {
    ApiStatus.NotConfigured -> stringResource(R.string.api_status_not_configured)
    ApiStatus.Unknown -> stringResource(R.string.api_status_unknown)
    is ApiStatus.Connected -> stringResource(R.string.status_connected)
    is ApiStatus.Failed -> stringResource(R.string.api_status_failed)
}

fun ApiStatus.color(): Color = when (this) {
    ApiStatus.NotConfigured -> SzRed
    ApiStatus.Unknown -> SzTextSecondary
    is ApiStatus.Connected -> SzGreen
    is ApiStatus.Failed -> SzRed
}
