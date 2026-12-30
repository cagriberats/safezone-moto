package com.example.myapplication.ui.map

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.myapplication.R
import com.example.myapplication.data.navigation.NavigationState
import com.example.myapplication.data.navigation.Route
import com.example.myapplication.data.navigation.RouteError
import com.example.myapplication.data.navigation.RouteKind
import com.example.myapplication.ui.components.message
import com.example.myapplication.ui.theme.SzAmber
import com.example.myapplication.ui.theme.SzGreen
import com.example.myapplication.ui.theme.SzRed
import java.util.Locale
import kotlin.math.roundToInt

val FastestRouteColor = Color(0xFF2F80FF)

/** Uzun basılan nokta için seçenekler. */
@Composable
fun PressedPointPanel(saving: Boolean, onSetDestination: () -> Unit, onAddPothole: () -> Unit, onClose: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onSetDestination, modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.route_set_destination), color = Color.Black)
        }
        OutlinedButton(onClick = onAddPothole, enabled = !saving, modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.route_add_pothole))
        }
        TextButton(onClick = onClose) { Text(stringResource(R.string.map_close)) }
    }
}

@Composable
fun AddHazardMessage(state: AddHazardState, onClose: () -> Unit) {
    val (text, color) = when (state) {
        AddHazardState.Idle -> return
        AddHazardState.Saving -> stringResource(R.string.map_sending) to MaterialTheme.colorScheme.onSurfaceVariant
        is AddHazardState.Added -> stringResource(R.string.route_pothole_added, state.id) to SzGreen
        is AddHazardState.NoRoad -> stringResource(R.string.route_pothole_no_road, state.distanceM) to SzAmber
        is AddHazardState.Failed -> state.error.message() to SzRed
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, color = color, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        if (state != AddHazardState.Saving) TextButton(onClick = onClose) { Text(stringResource(R.string.map_close)) }
    }
}

/** Rota seçenekleri (başlamadan önce) ya da kalan yol (sürüşte). Yol tarifi bilerek yoktur. */
@Composable
fun NavigationPanel(
    state: NavigationState,
    onSelect: (RouteKind) -> Unit,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
) {
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        state.error?.let { error ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(error.message(), color = SzRed, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = onRetry) { Text(stringResource(R.string.map_retry)) }
            }
        }
        val plan = state.plan
        when {
            state.arrived -> Text(stringResource(R.string.route_arrived), color = SzGreen, style = MaterialTheme.typography.titleMedium)

            state.active && plan != null -> {
                val kind = if (plan.same) RouteKind.SAFEST else state.selected
                Text(kind.label(plan.same), color = kind.color(), style = MaterialTheme.typography.titleMedium)
                state.remaining?.let {
                    Text(summary(it.distanceM, it.durationS, it.hazards), style = MaterialTheme.typography.titleMedium)
                }
                if (state.loading) {
                    Text(stringResource(R.string.route_recalculating), color = SzAmber, style = MaterialTheme.typography.bodyMedium)
                }
            }

            plan != null -> {
                if (plan.same) {
                    RouteOption(RouteKind.SAFEST, plan.safest, same = true, selected = true, onClick = {})
                } else {
                    RouteOption(RouteKind.SAFEST, plan.safest, false, state.selected == RouteKind.SAFEST) { onSelect(RouteKind.SAFEST) }
                    RouteOption(RouteKind.FASTEST, plan.fastest, false, state.selected == RouteKind.FASTEST) { onSelect(RouteKind.FASTEST) }
                }
                Text(stringResource(R.string.route_time_note), color = secondary, style = MaterialTheme.typography.bodyMedium)
            }

            state.loading -> Text(stringResource(R.string.route_loading), color = secondary)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (plan != null && !state.active) {
                Button(onClick = onStart, enabled = !state.loading, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.route_start), color = Color.Black)
                }
            }
            OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                Text(
                    stringResource(
                        when {
                            state.active -> R.string.route_stop
                            state.arrived -> R.string.map_close
                            else -> R.string.route_cancel
                        }
                    )
                )
            }
        }
    }
}

@Composable
private fun RouteOption(kind: RouteKind, route: Route, same: Boolean, selected: Boolean, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = if (selected) BorderStroke(2.dp, kind.color()) else null,
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(12.dp).background(kind.color(), CircleShape))
            Column(Modifier.padding(start = 12.dp)) {
                Text(kind.label(same), style = MaterialTheme.typography.titleMedium)
                val toll = if (route.toll) " · " + stringResource(R.string.route_toll) else ""
                Text(
                    summary(route.distanceM, route.durationS, route.hazardCount) + toll,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun RouteKind.label(same: Boolean): String = stringResource(
    when {
        same -> R.string.route_same
        this == RouteKind.FASTEST -> R.string.route_fastest
        else -> R.string.route_safest
    }
)

private fun RouteKind.color(): Color = if (this == RouteKind.FASTEST) FastestRouteColor else SzGreen

/** "4,6 km · ~5 dk · 1 çukur" */
@Composable
private fun summary(distanceM: Double, durationS: Double, hazards: Int): String {
    val distance = if (distanceM < 1000) {
        stringResource(R.string.map_distance_m, (distanceM / 10).roundToInt() * 10)
    } else {
        stringResource(R.string.route_km, String.format(Locale("tr"), "%.1f", distanceM / 1000))
    }
    val minutes = stringResource(R.string.route_minutes, (durationS / 60).roundToInt().coerceAtLeast(1))
    val count = if (hazards == 0) stringResource(R.string.route_no_hazard) else stringResource(R.string.route_hazards, hazards)
    return "$distance · $minutes · $count"
}

@Composable
private fun RouteError.message(): String = when (this) {
    RouteError.NoLocation -> stringResource(R.string.route_error_no_location)
    RouteError.OutsideRegion -> stringResource(R.string.route_error_outside)
    RouteError.NotFound -> stringResource(R.string.route_error_not_found)
    is RouteError.Api -> error.message()
}
