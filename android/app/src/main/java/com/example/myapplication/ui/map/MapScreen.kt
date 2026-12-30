package com.example.myapplication.ui.map

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.myapplication.R
import com.example.myapplication.data.model.GeoPoint
import com.example.myapplication.data.model.Hazard
import com.example.myapplication.data.model.NearbyHazard
import com.example.myapplication.data.navigation.NavigationState
import com.example.myapplication.data.navigation.RouteKind
import com.example.myapplication.data.region.ServiceRegion
import com.example.myapplication.data.ride.RideMark
import com.example.myapplication.data.remote.ApiError
import com.example.myapplication.data.repository.HazardListState
import com.example.myapplication.ui.AppViewModelProvider
import com.example.myapplication.ui.components.LOCATION_PERMISSIONS
import com.example.myapplication.ui.components.SafeZoneTopBar
import com.example.myapplication.ui.components.StatusRow
import com.example.myapplication.ui.components.color
import com.example.myapplication.ui.components.label
import com.example.myapplication.ui.components.message
import com.example.myapplication.ui.theme.SzAmber
import com.example.myapplication.ui.theme.SzRed
import com.example.myapplication.ui.components.rememberLocationPermissionLauncher
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun MapScreen(
    onBack: () -> Unit,
    viewModel: MapViewModel = viewModel(factory = AppViewModelProvider.Factory),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigation by viewModel.navigation.collectAsStateWithLifecycle()
    val addHazard by viewModel.addHazard.collectAsStateWithLifecycle()
    val rideMarks by viewModel.rideMarks.state.collectAsStateWithLifecycle()
    var pressed by remember { mutableStateOf<GeoPoint?>(null) }
    val permissionLauncher = rememberLocationPermissionLauncher { viewModel.onPermissionChanged() }

    // Ekran ilk açıldığında izin yoksa bir kez sor (reddedilirse tekrar tekrar sorma).
    var askedOnce by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!state.hasLocationPermission && !askedOnce) {
            askedOnce = true
            permissionLauncher.launch(LOCATION_PERMISSIONS)
        }
    }
    // Kullanıcı sistem ayarlarından izin verip dönerse yakala.
    // Ekran görünürken sunucudan düzenli yenile, arka plandayken durdur.
    LifecycleResumeEffect(Unit) {
        viewModel.onPermissionChanged()
        viewModel.onScreenVisible()
        onPauseOrDispose { viewModel.onScreenHidden() }
    }

    Scaffold(topBar = { SafeZoneTopBar(stringResource(R.string.map_title), onBack) }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                HazardMap(state, navigation, pressed, rideMarks.marks, viewModel.region, onLongPress = {
                    pressed = it
                    viewModel.dismissAddHazard()
                })
            }

            pressed?.let { point ->
                PressedPointPanel(
                    saving = addHazard == AddHazardState.Saving,
                    onSetDestination = {
                        pressed = null
                        viewModel.navigator.setDestination(point)
                    },
                    onAddPothole = {
                        pressed = null
                        viewModel.addPothole(point)
                    },
                    onClose = { pressed = null },
                )
            }
            AddHazardMessage(addHazard, viewModel::dismissAddHazard)
            if (navigation.destination != null) {
                NavigationPanel(
                    state = navigation,
                    onSelect = viewModel.navigator::select,
                    onStart = viewModel.navigator::start,
                    onCancel = viewModel.navigator::cancel,
                    onRetry = viewModel.navigator::retry,
                )
            } else if (pressed == null) {
                Text(
                    stringResource(R.string.route_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            StatusRow(
                label = stringResource(R.string.map_my_location),
                value = state.locationStatus.label(),
                color = state.locationStatus.color(),
            )

            // Kocaeli dışı: GPS gösterilmeye devam eder, sadece kayıt oluşturma kapalıdır.
            if (state.isInRegion == false) {
                Text(
                    stringResource(R.string.region_outside_map, viewModel.region.name),
                    style = MaterialTheme.typography.bodyMedium,
                    color = SzAmber,
                )
            }

            if (!state.hasLocationPermission) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.map_permission_denied),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { permissionLauncher.launch(LOCATION_PERMISSIONS) }) {
                        Text(stringResource(R.string.map_permission_grant))
                    }
                }
            }

            // Rota varken harita büyük kalsın: sunucu ayrıntıları ve yakındakiler gizlenir.
            if (navigation.destination != null) return@Column

            ServerSection(
                hazards = state.hazards,
                testSend = state.testSend,
                canSendTest = state.isInRegion == true && state.hazards.error != ApiError.NotConfigured,
                sendBlockedReason = when (state.isInRegion) {
                    null -> stringResource(R.string.map_send_test_needs_location)
                    false -> stringResource(R.string.region_outside_short, viewModel.region.name)
                    true -> null
                },
                nextAutoRetrySeconds = state.nextAutoRetrySeconds,
                onRefresh = viewModel::refreshNow,
                onSendTest = viewModel::sendTestHazard,
                onDismissTest = viewModel::dismissTestResult,
            )

            NearbySection(state.nearby, viewModel.region.name)
        }
    }
}

@Composable
private fun HazardMap(
    state: MapUiState,
    navigation: NavigationState,
    pressed: GeoPoint?,
    marks: List<RideMark>,
    region: ServiceRegion,
    onLongPress: (GeoPoint) -> Unit,
) {
    val mapState = rememberSafeZoneMapState()
    var selectedHazardId by rememberSaveable { mutableStateOf<Long?>(null) }
    val selectedHazard = state.hazards.items.firstOrNull { it.id == selectedHazardId }

    val plan = navigation.plan
    val routes = remember(plan, navigation.selected, navigation.active) {
        when {
            plan == null -> emptyList()
            plan.same -> listOf(MapRoute(RouteKind.SAFEST, plan.safest, selected = true))
            // Sürüşte sadece seçilen rota.
            navigation.active -> listOf(MapRoute(navigation.selected, plan.route(navigation.selected), selected = true))
            else -> RouteKind.entries.map { MapRoute(it, plan.route(it), selected = it == navigation.selected) }
        }
    }
    val pins = remember(navigation.destination, pressed, marks) {
        marks.map { MapPin(it.location, MapPinKind.MARK) } + listOfNotNull(
            navigation.destination?.let { MapPin(it, MapPinKind.DESTINATION) },
            pressed?.let { MapPin(it, MapPinKind.PRESSED) },
        )
    }
    val density = LocalDensity.current
    // Yeni rota gelince ikisini de göster; sürüş başlayınca kullanıcıya dön.
    LaunchedEffect(plan, mapState.isReady, navigation.active) {
        if (!mapState.isReady || plan == null) return@LaunchedEffect
        if (!navigation.active) {
            mapState.fitTo(plan.fastest.points + plan.safest.points, with(density) { ROUTE_FIT_PADDING_DP.dp.roundToPx() })
        }
    }
    LaunchedEffect(navigation.active, mapState.isReady) {
        if (navigation.active && mapState.isReady) state.userLocation?.let(mapState::focusOn)
    }

    // İlk odaklanma ve takip modu SafeZoneMapState içinde yönetilir.
    Box(Modifier.fillMaxSize()) {
        SafeZoneMap(
            state = mapState,
            region = region,
            // İzin yoksa konum noktası çizilmez.
            userLocation = state.userLocation.takeIf { state.hasLocationPermission },
            hazards = state.hazards.items,
            onHazardClick = { selectedHazardId = it },
            routes = routes,
            pins = pins,
            onLongPress = onLongPress,
            modifier = Modifier.fillMaxSize(),
        )

        Button(
            onClick = { state.userLocation?.let(mapState::focusOn) },
            // Kocaeli dışındaysan kamera oraya gidemez (harita Kocaeli ile sınırlı).
            enabled = state.userLocation != null && state.hasLocationPermission && state.isInRegion == true,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp),
        ) {
            Text(stringResource(R.string.map_center_on_me), color = Color.Black)
        }

        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ZoomButton(stringResource(R.string.map_zoom_in), mapState::zoomIn)
            ZoomButton(stringResource(R.string.map_zoom_out), mapState::zoomOut)
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            selectedHazard?.let { HazardInfoCard(it, onClose = { selectedHazardId = null }) }
            // OpenFreeMap / OpenMapTiles / OpenStreetMap atfı her zaman görünür.
            Text(
                text = stringResource(R.string.map_attribution),
                fontSize = 11.sp,
                color = Color.White,
                modifier = Modifier
                    .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun ZoomButton(text: String, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        modifier = Modifier.size(48.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
    ) {
        Text(text, fontSize = 22.sp)
    }
}

/** Marker'a dokunulunca açılan bilgi kartı: tür, açıklama, kaynak. */
@Composable
private fun HazardInfoCard(hazard: Hazard, onClose: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    hazard.type.label(),
                    style = MaterialTheme.typography.titleMedium,
                    color = hazard.type.color(),
                )
                Text(hazard.details(), style = MaterialTheme.typography.bodyMedium)
                Text(
                    "${hazard.source.label()} · #${hazard.id}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onClose) { Text(stringResource(R.string.map_close)) }
        }
    }
}

/** Sunucu bağlantısı, son yükleme, hata/boş durumları, "Yenile" ve "Test kaydı gönder". */
@Composable
private fun ServerSection(
    hazards: HazardListState,
    testSend: SendState,
    canSendTest: Boolean,
    sendBlockedReason: String?,
    nextAutoRetrySeconds: Int?,
    onRefresh: () -> Unit,
    onSendTest: () -> Unit,
    onDismissTest: () -> Unit,
) {
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = when {
                    hazards.isLoading && hazards.loadedAtMillis == null -> stringResource(R.string.map_hazards_loading)
                    hazards.loadedAtMillis != null -> stringResource(
                        R.string.map_hazards_loaded,
                        hazards.items.size,
                        formatTime(hazards.loadedAtMillis),
                    )
                    else -> stringResource(R.string.map_hazards_not_loaded)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = secondary,
                modifier = Modifier.weight(1f),
            )
            if (hazards.error != ApiError.NotConfigured) {
                TextButton(onClick = onRefresh, enabled = !hazards.isLoading) {
                    Text(stringResource(if (hazards.error != null) R.string.map_retry else R.string.map_refresh))
                }
            }
        }

        hazards.error?.let { error ->
            Text(error.message(), style = MaterialTheme.typography.bodyMedium, color = SzRed)
            if (nextAutoRetrySeconds != null && error != ApiError.NotConfigured) {
                Text(
                    stringResource(R.string.map_auto_retry, nextAutoRetrySeconds),
                    style = MaterialTheme.typography.bodyMedium,
                    color = secondary,
                )
            }
            if (hazards.loadedAtMillis != null) {
                Text(stringResource(R.string.map_hazards_stale), style = MaterialTheme.typography.bodyMedium, color = secondary)
            }
        }
        if (hazards.error == null && hazards.loadedAtMillis != null && hazards.items.isEmpty()) {
            Text(stringResource(R.string.map_no_hazards), style = MaterialTheme.typography.bodyMedium, color = secondary)
        }
        if (hazards.total > hazards.items.size) {
            Text(
                stringResource(R.string.map_hazards_truncated, hazards.items.size, hazards.total),
                style = MaterialTheme.typography.bodyMedium,
                color = secondary,
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onSendTest, enabled = canSendTest && testSend != SendState.Sending) {
                Text(stringResource(R.string.map_send_test))
            }
            val result = when (testSend) {
                SendState.Idle -> if (!canSendTest) sendBlockedReason else null
                SendState.Sending -> stringResource(R.string.map_sending)
                is SendState.Sent -> stringResource(R.string.map_send_test_ok, testSend.id)
                is SendState.Failed -> testSend.error.message()
            }
            result?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (testSend is SendState.Failed) SzRed else secondary,
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 8.dp),
                )
            }
            if (testSend is SendState.Sent || testSend is SendState.Failed) {
                TextButton(onClick = onDismissTest) { Text(stringResource(R.string.map_close)) }
            }
        }
    }
}

/** GET /hazards/nearby: kullanıcının 1 km yakınındaki kayıtlar, yakından uzağa. */
@Composable
private fun NearbySection(nearby: NearbyState, regionName: String) {
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    Text(
        stringResource(R.string.map_nearby_title, MapViewModel.NEARBY_RADIUS_M.toInt()),
        style = MaterialTheme.typography.titleMedium,
    )
    when (nearby) {
        NearbyState.WaitingForLocation -> Text(stringResource(R.string.map_nearby_waiting), color = secondary)
        NearbyState.OutsideRegion -> Text(stringResource(R.string.region_outside_nearby, regionName), color = secondary)
        NearbyState.Loading -> Text(stringResource(R.string.map_hazards_loading), color = secondary)
        is NearbyState.Failed -> Text(nearby.error.message(), color = SzRed)
        is NearbyState.Loaded -> if (nearby.items.isEmpty()) {
            Text(stringResource(R.string.map_nearby_empty), color = secondary)
        } else {
            LazyColumn(
                modifier = Modifier.heightIn(max = 150.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(nearby.items, key = { it.hazard.id }) { NearbyItem(it) }
            }
        }
    }
}

@Composable
private fun NearbyItem(item: NearbyHazard) {
    val hazard = item.hazard
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(
                text = "${hazard.type.label()} · ${stringResource(R.string.map_distance_m, item.distanceMeters.toInt())}",
                style = MaterialTheme.typography.titleMedium,
                color = hazard.type.color(),
            )
            Text(
                "${hazard.details()} · ${hazard.source.label()}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** "20:16:58 · 37 km/sa · skor 0.91" (bilinmeyen alanlar yazılmaz). */
@Composable
private fun Hazard.details(): String = listOfNotNull(
    formatTime(timestampMillis),
    speedKmh?.let { stringResource(R.string.map_hazard_speed, it.toInt()) },
    confidence?.let { stringResource(R.string.map_hazard_score, it) },
).joinToString(" · ")

private fun formatTime(millis: Long): String =
    SimpleDateFormat("dd.MM HH:mm:ss", Locale.getDefault()).format(Date(millis))
