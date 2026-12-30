package com.example.myapplication.ui.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.util.Log
import android.view.Gravity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.myapplication.data.model.GeoPoint
import com.example.myapplication.data.model.Hazard
import com.example.myapplication.data.model.HazardType
import com.example.myapplication.data.navigation.Route
import com.example.myapplication.data.navigation.RouteKind
import com.example.myapplication.data.region.ServiceRegion
import com.example.myapplication.ui.components.color
import com.example.myapplication.ui.theme.SzGreen
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/** OpenFreeMap'in ücretsiz, anahtarsız koyu stili (OpenStreetMap verisi). */
private const val STYLE_URL = "https://tiles.openfreemap.org/styles/dark"

private const val HAZARD_SOURCE = "safezone-hazards"
private const val HAZARD_LAYER = "safezone-hazards-layer"
private const val ROUTE_SOURCE = "safezone-route"
private const val ROUTE_LAYER = "safezone-route-layer"
private const val PIN_SOURCE = "safezone-pin"
private const val PIN_LAYER = "safezone-pin-layer"
private const val PROP_COLOR = "color"
private const val PROP_WIDTH = "width"
private const val PROP_OPACITY = "opacity"
private const val PROP_SORT = "sort"
private const val USER_SOURCE = "safezone-user"
private const val USER_LAYER = "safezone-user-layer"
private const val REGION_SOURCE = "safezone-region"
private const val REGION_LAYER = "safezone-region-layer"
private const val PROP_ID = "id"
private const val PROP_ICON = "icon"

private const val USER_ZOOM = 16.0
private const val FOLLOW_EASE_MS = 800
private const val TAG = "SafeZoneMap"

/**
 * Kamera sınırı: harita merkezi Kocaeli kutusunun bu kadar derece dışına çıkamaz (~25 km pay).
 * Tam il sınırına kilitlemek kenardaki yolları ekranın ortasına almayı engellerdi; bu yüzden biraz geniş.
 */
private const val CAMERA_MARGIN_DEG = 0.25
/** Bundan fazla uzaklaşılamaz (tüm Kocaeli + çevresi görünür, ama Türkiye/dünya görünmez). */
private const val MIN_ZOOM = 7.5
private const val REGION_PADDING_DP = 16

/** Haritayı ekrandaki butonlardan kontrol etmek için (odaklanma, yakınlaştırma). */
@Stable
class SafeZoneMapState {
    internal var map: MapLibreMap? = null

    /** Stil yüklendi ve harita kullanıma hazır. */
    var isReady by mutableStateOf(false)
        internal set

    /**
     * Takip modu: açıkken kamera her yeni konumda kullanıcıyı ortalar (yakınlık korunur).
     * Kullanıcı haritayı parmakla kaydırınca kapanır; "Konumum" butonu tekrar açar.
     */
    var isFollowing by mutableStateOf(true)
        internal set

    internal var hasCenteredOnce = false

    /** Kullanıcı hizmet bölgesi dışındaysa kamera ona gitmez (harita Kocaeli'de kalır). */
    internal var region: ServiceRegion? = null

    /** "Konumum": kullanıcıya yakınlaş ve takibi yeniden aç. */
    fun focusOn(point: GeoPoint) {
        isFollowing = true
        map?.animateCamera(CameraUpdateFactory.newLatLngZoom(point.toLatLng(), USER_ZOOM))
    }

    /** Yeni konum geldiğinde çağrılır; haritayı yeniden oluşturmadan sadece kamerayı kaydırır. */
    internal fun onUserLocation(point: GeoPoint) {
        val map = map ?: return
        if (region?.contains(point) == false) return // bölge dışında: GPS çalışır, kamera Kocaeli'de kalır
        when {
            !hasCenteredOnce -> {
                hasCenteredOnce = true
                map.moveCamera(CameraUpdateFactory.newLatLngZoom(point.toLatLng(), USER_ZOOM))
            }
            isFollowing -> map.easeCamera(CameraUpdateFactory.newLatLng(point.toLatLng()), FOLLOW_EASE_MS)
        }
    }

    /** Rotanın tamamını ekrana sığdırır (takip kapanır ki kamera geri kaçmasın). */
    fun fitTo(points: List<GeoPoint>, paddingPx: Int) {
        if (points.size < 2) return
        isFollowing = false
        hasCenteredOnce = true
        val bounds = LatLngBounds.Builder().includes(points.map { it.toLatLng() }).build()
        map?.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds, paddingPx))
    }

    fun zoomIn() {
        map?.animateCamera(CameraUpdateFactory.zoomIn())
    }

    fun zoomOut() {
        map?.animateCamera(CameraUpdateFactory.zoomOut())
    }
}

/** Haritada çizilecek rota. [selected] olan önde ve kalın çizilir. */
data class MapRoute(val kind: RouteKind, val route: Route, val selected: Boolean)

enum class MapPinKind(internal val color: String) {
    DESTINATION("#2ECC71"),

    /** Uzun basılan nokta. */
    PRESSED("#FFB300"),

    /** Sürüşte "bildir" denen, türü henüz sorulmamış yer. */
    MARK("#B36BFF"),
}

data class MapPin(val point: GeoPoint, val kind: MapPinKind)

@Composable
fun rememberSafeZoneMapState(): SafeZoneMapState = remember { SafeZoneMapState() }

/**
 * MapLibre MapView'in Compose sarmalayıcısı.
 * Kullanıcı konumu mavi nokta, tehlikeler özel ikonlu katman olarak çizilir.
 * Bir tehlikeye dokunulunca [onHazardClick] o tehlikenin id'si ile, boş yere dokunulunca null ile çağrılır.
 */
@Composable
fun SafeZoneMap(
    state: SafeZoneMapState,
    region: ServiceRegion,
    userLocation: GeoPoint?,
    hazards: List<Hazard>,
    onHazardClick: (Long?) -> Unit,
    routes: List<MapRoute>,
    pins: List<MapPin>,
    onLongPress: (GeoPoint) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val currentOnHazardClick by rememberUpdatedState(onHazardClick)
    val currentOnLongPress by rememberUpdatedState(onLongPress)
    var style by remember { mutableStateOf<Style?>(null) }

    val mapView = remember {
        Log.d(TAG, "MapView OLUŞTURULDU")
        MapView(context).apply {
            onCreate(null)
            getMapAsync { map ->
                state.map = map
                state.region = region
                // Parmakla kaydırma takibi kapatır; buton/animasyon hareketleri kapatmaz.
                map.addOnCameraMoveStartedListener { reason ->
                    if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                        state.isFollowing = false
                    }
                }
                // İlk açılış: Kocaeli merkezi; stil yüklenince tüm il ekrana sığdırılır.
                map.cameraPosition = CameraPosition.Builder().target(region.center.toLatLng()).zoom(8.0).build()
                map.setLatLngBoundsForCameraTarget(region.bounds(CAMERA_MARGIN_DEG))
                map.setMinZoomPreference(MIN_ZOOM)
                map.uiSettings.apply {
                    isLogoEnabled = false
                    isAttributionEnabled = true // MapLibre'nin "i" atıf butonu da açık kalsın.
                    setAttributionTintColor(SzGreen.toArgb())
                    // "i" butonu sağ altta dursun; sol alttaki atıf yazısıyla çakışmasın.
                    attributionGravity = Gravity.BOTTOM or Gravity.END
                    val margin = (8 * resources.displayMetrics.density).toInt()
                    setAttributionMargins(0, 0, margin, margin)
                    isCompassEnabled = true
                    isRotateGesturesEnabled = false // Sürüşte haritanın yanlışlıkla dönmesini önler.
                }
                map.setStyle(Style.Builder().fromUri(STYLE_URL)) { loaded ->
                    Log.d(TAG, "Harita stili YÜKLENDİ")
                    setUpLayers(loaded, region)
                    if (!state.hasCenteredOnce) {
                        val padding = (REGION_PADDING_DP * resources.displayMetrics.density).toInt()
                        map.moveCamera(CameraUpdateFactory.newLatLngBounds(region.bounds(0.0), padding))
                        Log.d(TAG, "Kamera Kocaeli'ye sığdırıldı: ${map.cameraPosition}")
                    }
                    style = loaded
                    state.isReady = true
                }
                map.addOnMapLongClickListener { latLng ->
                    currentOnLongPress(GeoPoint(latLng.latitude, latLng.longitude))
                    true
                }
                map.addOnMapClickListener { latLng ->
                    val screen = map.projection.toScreenLocation(latLng)
                    val features = map.queryRenderedFeatures(
                        screen.toTouchRect(24 * resources.displayMetrics.density),
                        HAZARD_LAYER,
                    )
                    val id = features.firstOrNull()?.getNumberProperty(PROP_ID)?.toLong()
                    currentOnHazardClick(id)
                    id != null
                }
            }
        }
    }

    MapViewLifecycle(mapView)

    // Veri değiştikçe GeoJSON kaynaklarını güncelle (stil yüklendikten sonra).
    LaunchedEffect(style, hazards) {
        style?.getSourceAs<GeoJsonSource>(HAZARD_SOURCE)?.setGeoJson(hazards.toFeatureCollection())
    }
    LaunchedEffect(style, routes) {
        style?.getSourceAs<GeoJsonSource>(ROUTE_SOURCE)?.setGeoJson(FeatureCollection.fromFeatures(routes.map { it.toFeature() }))
    }
    LaunchedEffect(style, pins) {
        val features = pins.map { pin ->
            Feature.fromGeometry(pin.point.toPoint()).apply {
                addStringProperty(PROP_COLOR, pin.kind.color)
            }
        }
        style?.getSourceAs<GeoJsonSource>(PIN_SOURCE)?.setGeoJson(FeatureCollection.fromFeatures(features))
    }
    LaunchedEffect(style, userLocation) {
        val loaded = style ?: return@LaunchedEffect
        val features = userLocation?.let { listOf(Feature.fromGeometry(it.toPoint())) } ?: emptyList()
        // Harita ve katmanlar yeniden oluşturulmaz: sadece mevcut kaynağın verisi değişir.
        loaded.getSourceAs<GeoJsonSource>(USER_SOURCE)?.setGeoJson(FeatureCollection.fromFeatures(features))
        if (userLocation != null) {
            Log.d(TAG, "Konum işareti güncellendi: ${userLocation.latitude}, ${userLocation.longitude}")
            state.onUserLocation(userLocation)
        }
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}

/** MapView yaşam döngüsünü ekranın (NavBackStackEntry) yaşam döngüsüne bağlar. */
@Composable
private fun MapViewLifecycle(mapView: MapView) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, mapView) {
        var started = false
        var resumed = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> { mapView.onStart(); started = true }
                Lifecycle.Event.ON_RESUME -> { mapView.onResume(); resumed = true }
                Lifecycle.Event.ON_PAUSE -> { mapView.onPause(); resumed = false }
                Lifecycle.Event.ON_STOP -> { mapView.onStop(); started = false }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (resumed) mapView.onPause()
            if (started) mapView.onStop()
            mapView.onDestroy()
        }
    }
}

private fun MapView.setUpLayers(style: Style, region: ServiceRegion) {
    val density = resources.displayMetrics.density

    // Kocaeli il sınırı: ince yeşil çizgi (tehlikelerin altında).
    val outlines = region.outlines.map { ring -> Feature.fromGeometry(LineString.fromLngLats(ring.map { it.toPoint() })) }
    style.addSource(GeoJsonSource(REGION_SOURCE, FeatureCollection.fromFeatures(outlines)))
    style.addLayer(
        LineLayer(REGION_LAYER, REGION_SOURCE).withProperties(
            PropertyFactory.lineColor(SzGreen.toArgb()),
            PropertyFactory.lineWidth(2f),
            PropertyFactory.lineOpacity(0.7f),
        )
    )

    // Rotalar çukur ikonlarının altında; seçili rota diğerinin üstünde.
    style.addSource(GeoJsonSource(ROUTE_SOURCE, FeatureCollection.fromFeatures(emptyList())))
    style.addLayer(
        LineLayer(ROUTE_LAYER, ROUTE_SOURCE).withProperties(
            PropertyFactory.lineColor(Expression.toColor(Expression.get(PROP_COLOR))),
            PropertyFactory.lineWidth(Expression.get(PROP_WIDTH)),
            PropertyFactory.lineOpacity(Expression.get(PROP_OPACITY)),
            PropertyFactory.lineSortKey(Expression.get(PROP_SORT)),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        )
    )
    style.addSource(GeoJsonSource(PIN_SOURCE, FeatureCollection.fromFeatures(emptyList())))
    style.addLayer(
        CircleLayer(PIN_LAYER, PIN_SOURCE).withProperties(
            PropertyFactory.circleRadius(10f),
            PropertyFactory.circleColor(android.graphics.Color.WHITE),
            PropertyFactory.circleStrokeWidth(5f),
            PropertyFactory.circleStrokeColor(Expression.toColor(Expression.get(PROP_COLOR))),
        )
    )

    HazardType.entries.forEach { type ->
        style.addImage(type.iconName(), hazardIcon(type.color().toArgb(), density))
    }

    style.addSource(GeoJsonSource(HAZARD_SOURCE, FeatureCollection.fromFeatures(emptyList())))
    style.addLayer(
        SymbolLayer(HAZARD_LAYER, HAZARD_SOURCE).withProperties(
            PropertyFactory.iconImage(Expression.get(PROP_ICON)),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
        )
    )

    style.addSource(GeoJsonSource(USER_SOURCE, FeatureCollection.fromFeatures(emptyList())))
    style.addLayer(
        CircleLayer(USER_LAYER, USER_SOURCE).withProperties(
            PropertyFactory.circleRadius(8f),
            PropertyFactory.circleColor(USER_DOT_COLOR),
            PropertyFactory.circleStrokeWidth(3f),
            PropertyFactory.circleStrokeColor(android.graphics.Color.WHITE),
        )
    )
}

private const val USER_DOT_COLOR = 0xFF2F80FF.toInt()

/** Özel tehlike ikonu: türüne göre renkli daire, beyaz kenar, ortada "!". */
private fun hazardIcon(color: Int, density: Float): Bitmap {
    val size = (36 * density).toInt()
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val center = size / 2f
    val stroke = 3 * density
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    paint.color = android.graphics.Color.WHITE
    canvas.drawCircle(center, center, center, paint)
    paint.color = color
    canvas.drawCircle(center, center, center - stroke, paint)

    paint.color = android.graphics.Color.WHITE
    paint.textAlign = Paint.Align.CENTER
    paint.textSize = 22 * density
    paint.isFakeBoldText = true
    val textY = center - (paint.descent() + paint.ascent()) / 2
    canvas.drawText("!", center, textY, paint)
    return bitmap
}

/** Rota ekrana sığdırılırken bırakılan kenar payı. */
internal const val ROUTE_FIT_PADDING_DP = 48

private fun MapRoute.toFeature(): Feature =
    Feature.fromGeometry(LineString.fromLngLats(route.points.map { it.toPoint() })).apply {
        addStringProperty(PROP_COLOR, if (kind == RouteKind.FASTEST) "#2F80FF" else "#2ECC71")
        addNumberProperty(PROP_WIDTH, if (selected) 7 else 5)
        addNumberProperty(PROP_OPACITY, if (selected) 1.0 else 0.5)
        addNumberProperty(PROP_SORT, if (selected) 1 else 0)
    }

private fun HazardType.iconName() = "hazard-$name"

private fun List<Hazard>.toFeatureCollection(): FeatureCollection =
    FeatureCollection.fromFeatures(
        map { hazard ->
            Feature.fromGeometry(hazard.location.toPoint()).apply {
                addNumberProperty(PROP_ID, hazard.id)
                addStringProperty(PROP_ICON, hazard.type.iconName())
            }
        }
    )

/** Parmakla dokunmayı kolaylaştırmak için noktanın çevresinde küçük bir alan. */
private fun PointF.toTouchRect(radius: Float) = RectF(x - radius, y - radius, x + radius, y + radius)

private fun GeoPoint.toLatLng() = LatLng(latitude, longitude)

private fun ServiceRegion.bounds(marginDeg: Double): LatLngBounds = LatLngBounds.from(
    maxLat + marginDeg, maxLon + marginDeg, minLat - marginDeg, minLon - marginDeg,
)
private fun GeoPoint.toPoint(): Point = Point.fromLngLat(longitude, latitude)
