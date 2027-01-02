package com.motogps.android.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import com.motogps.android.R
import androidx.core.content.ContextCompat
import com.motogps.android.ai.AiDnaSelection
import com.motogps.android.ai.AiRouteIntent
import com.motogps.android.ai.ContextualRouteCommand
import com.motogps.android.ai.RouteComparisonOption
import com.motogps.android.map.SavedMapInfo
import com.motogps.android.routing.RoutePreferences
import com.motogps.android.viewmodel.MotoAiTestUiState
import com.motogps.android.viewmodel.NavigationReconnectPolicy
import com.motogps.android.viewmodel.PlaceSearchResult
import com.motogps.android.viewmodel.SavedCircularTour
import com.motogps.android.viewmodel.TourSession
import com.motogps.android.viewmodel.RouteOption
import com.motogps.android.viewmodel.ExplorerProfile
import com.motogps.android.viewmodel.SpeedPackPreviewMarker
import com.motogps.android.viewmodel.SpeedPackPreviewState
import com.motogps.android.viewmodel.SpeedPackWayStatus
import com.motogps.android.viewmodel.RoadDnaSummary
import com.motogps.android.viewmodel.RoadDnaElevation
import com.motogps.android.viewmodel.RoadDnaTerrainAnalysis
import com.motogps.android.viewmodel.RoadDnaPoi
import com.motogps.android.viewmodel.RoadDnaAreaAccess
import com.motogps.android.viewmodel.RouteAccessIssue
import com.motogps.android.viewmodel.RoadDnaRoadsideCandidate
import com.motogps.android.viewmodel.RoadDnaOfflineFilter
import com.motogps.android.viewmodel.RoadDnaCategories
import com.motogps.android.viewmodel.RoadDnaOnlineResult
import com.motogps.android.viewmodel.NavigationViewModel.RoadDnaZoneFocus
import com.motogps.android.viewmodel.RoadDnaOnlinePoi
import com.motogps.android.viewmodel.RoadDnaOnline
import org.json.JSONArray
import kotlin.math.roundToInt
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline

// Keep action icons within the configured material-icons-core set (Check/Place).
// Numbered stop markers are drawn separately from the route geometry.
// They do not affect Valhalla waypoints or the ESP32 BLE payload.
private val waypointIconCache = HashMap<Int, Bitmap>()
private val choiceIconCache = HashMap<Pair<Int, Boolean>, Bitmap>()

data class ItineraryChoicePin(
    val number: Int, val place: PlaceSearchResult, val selected: Boolean = false
)

private fun choiceMarkerIcon(map: MapView, number: Int, selected: Boolean): BitmapDrawable {
    val bitmap = choiceIconCache.getOrPut(number to selected) {
        val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (selected) Color.rgb(255, 190, 75) else Color.rgb(38, 110, 179)
        }
        canvas.drawCircle(32f, 32f, 27f, paint)
        paint.color = Color.WHITE
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f
        canvas.drawCircle(32f, 32f, 27f, paint)
        paint.style = Paint.Style.FILL
        paint.color = if (selected) Color.rgb(22, 25, 27) else Color.WHITE
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = android.graphics.Typeface.DEFAULT_BOLD
        paint.textSize = 28f
        canvas.drawText(number.toString(), 32f, 42f, paint)
        bmp
    }
    return BitmapDrawable(map.resources, bitmap)
}
private val speedPackIconCache = HashMap<SpeedPackWayStatus, Bitmap>()

private fun speedPackMarkerIcon(map: MapView, status: SpeedPackWayStatus): BitmapDrawable {
    val bitmap = speedPackIconCache.getOrPut(status) {
        val bmp = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = when (status) {
            SpeedPackWayStatus.COINCIDENT -> Color.rgb(255,182,50)
            SpeedPackWayStatus.DIFFERENT -> Color.rgb(204,105,105)
            SpeedPackWayStatus.UNVERIFIED -> Color.rgb(148,155,164)
            SpeedPackWayStatus.NEARBY_ONLY -> Color.rgb(91,165,226)
        }
        canvas.drawCircle(24f,24f,21f,paint)
        paint.color = Color.rgb(22,25,27)
        paint.style = Paint.Style.FILL
        canvas.drawRoundRect(11f,17f,37f,33f,3f,3f,paint)
        canvas.drawRect(17f,13f,25f,18f,paint)
        paint.color = Color.WHITE
        canvas.drawCircle(24f,25f,5f,paint)
        bmp
    }
    return BitmapDrawable(map.resources,bitmap)
}

private fun waypointMarkerIcon(map: MapView, number: Int): BitmapDrawable {
    val bitmap = waypointIconCache.getOrPut(number) {
        val diameter = 58
        val bmp = Bitmap.createBitmap(diameter, diameter, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(24, 102, 73)
            style = Paint.Style.FILL
        }
        canvas.drawCircle(29f, 29f, 24f, paint)
        paint.color = Color.WHITE
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f
        canvas.drawCircle(29f, 29f, 24f, paint)
        paint.style = Paint.Style.FILL
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = android.graphics.Typeface.create(
            android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
        paint.textSize = 26f
        canvas.drawText(number.toString(), 29f, 38f, paint)
        bmp
    }
    return BitmapDrawable(map.resources, bitmap)
}

@Composable
private fun BindMapViewLifecycle(mapView: MapView?) {
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, mapView) {
        val view = mapView ?: return@DisposableEffect onDispose {}
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        view.onResume()
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            view.onPause()
            view.onDetach()
        }
    }
}

// Recolor only the osmdroid base tiles (day/night toggle): overlays, route lines and markers stay
// untouched. The same cached MAPNIK tiles are reused in both modes.
private val nightMapFilter = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
    -0.20f, -0.20f, -0.20f, 0f, 185f,
    -0.19f, -0.19f, -0.19f, 0f, 193f,
    -0.18f, -0.18f, -0.18f, 0f, 190f,
     0f,     0f,     0f,    1f,   0f
)))

private fun applyMapNightMode(map: MapView, night: Boolean) {
    map.overlayManager.tilesOverlay.setColorFilter(if (night) nightMapFilter else null)
    map.invalidate()
}

// Lightweight typographic match for the circular ESP splash: bold italic
// sans-serif and a mint-green CHAT, without adding a font asset to the APK.
@Composable
private fun MotoChatAppBarTitle() {
    val green = MotoChatColors.Green
    val white = MaterialTheme.colorScheme.onSurface
    val wordmark = buildAnnotatedString {
        withStyle(SpanStyle(color = white)) { append("MOTO ") }
        withStyle(SpanStyle(color = green)) { append("CHAT") }
        withStyle(SpanStyle(color = white)) { append(" GPS") }
    }
    Text(
        text = wordmark,
        style = MaterialTheme.typography.titleLarge.copy(
            fontWeight = FontWeight.ExtraBold,
            fontStyle = FontStyle.Italic
        ),
        maxLines = 1
    )
}

@Composable
fun RouteMapView(
    geoPoints: List<GeoPoint>,
    routeFitKey: String,
    nightMode: Boolean = true,
    currentLocation: Pair<Double, Double>? = null,
    destinationLocation: Pair<Double, Double>? = null,
    waypoints: List<PlaceSearchResult> = emptyList(),
    onWaypointLongPress: ((Double, Double) -> Unit)? = null,
    roadDnaPois: List<RoadDnaPoi> = emptyList(),
    onRoadDnaPoiClick: ((RoadDnaPoi) -> Unit)? = null,
    roadsideProposal: RoadDnaRoadsideCandidate? = null,
    areaAccesses: List<RoadDnaOnlinePoi> = emptyList(),
    onAreaAccessClick: ((RoadDnaOnlinePoi) -> Unit)? = null,
    onlineSuggestions: List<RoadDnaOnlinePoi> = emptyList(),
    onOnlineSuggestionClick: ((RoadDnaOnlinePoi) -> Unit)? = null,
    onMapReady: ((MapView) -> Unit)? = null,
    zoneFocus: RoadDnaZoneFocus? = null,
    modifier: Modifier = Modifier,
    speedPackMarkers: List<SpeedPackPreviewMarker> = emptyList(),
    accessFocusPoints: List<GeoPoint> = emptyList(),
    waypointNumberOffset: Int = 0,
    choicePins: List<ItineraryChoicePin> = emptyList(),
    onChoicePinClick: ((Int) -> Unit)? = null,
    comparisonRoute: List<GeoPoint> = emptyList()
) {
    // Route-fitting is deliberately one-shot per route ID, not per recomposition.\n    // The AndroidView.update callback runs on unrelated Compose changes (GPS,
    // dialog state, theme). Fit the whole route only when its identity changes.
    // A plain remembered cell avoids recomposition just to record the fitted key.
    val lastFitKey = remember { arrayOfNulls<String>(1) }
    var routeMapInstance by remember { mutableStateOf<MapView?>(null) }
    BindMapViewLifecycle(routeMapInstance)
    AndroidView(
        factory = { context ->
            Configuration.getInstance().userAgentValue = context.packageName
            MapView(context).apply {
                setTileSource(TileSourceFactory.MAPNIK)
                applyMapNightMode(this, nightMode)
                setMultiTouchControls(true)
                routeMapInstance = this
            }
        },
        update = { mapView ->
            onMapReady?.invoke(mapView)
            applyMapNightMode(mapView, nightMode)
            mapView.overlays.clear()
            if (onWaypointLongPress != null) {
                mapView.overlays.add(MapEventsOverlay(object : MapEventsReceiver {
                    override fun singleTapConfirmedHelper(p: GeoPoint?): Boolean = false

                    override fun longPressHelper(p: GeoPoint?): Boolean {
                        if (p == null) return false
                        onWaypointLongPress(p.latitude, p.longitude)
                        return true
                    }
                }))
            }
            val viewPoints = mutableListOf<GeoPoint>()
            if (geoPoints.size >= 2) {
                mapView.overlays.add(Polyline().apply {
                    setPoints(geoPoints)
                    outlinePaint.color = android.graphics.Color.rgb(80, 217, 149) // Dark Touring route green
                    outlinePaint.strokeWidth = 12f
                })
                viewPoints.addAll(geoPoints)
            }
            // Optional proposal geometry from Valhalla, not a straight-line connector.
            if (comparisonRoute.size >= 2) {
                mapView.overlays.add(Polyline().apply {
                    setPoints(comparisonRoute)
                    outlinePaint.color = Color.rgb(255, 184, 66)
                    outlinePaint.strokeWidth = 8f
                })
            }
            // Draw the actual executed circle, not the GPS/route center.
            // This visual overlay does not modify map fit or routing.
            zoneFocus?.let { area ->
                val radiusMeters = area.radiusKm * 1000.0
                val latDelta = radiusMeters / 111195.0
                val lonDelta = radiusMeters /
                    (111195.0 * kotlin.math.cos(Math.toRadians(area.latitude))
                        .coerceAtLeast(0.02))
                val ring = (0..48).map { i ->
                    val angle = i * 2.0 * Math.PI / 48.0
                    GeoPoint(
                        (area.latitude + latDelta * kotlin.math.cos(angle))
                            .coerceIn(-90.0, 90.0),
                        (area.longitude + lonDelta * kotlin.math.sin(angle))
                            .coerceIn(-180.0, 180.0)
                    )
                }
                mapView.overlays.add(Polyline().apply {
                    setPoints(ring)
                    outlinePaint.color = android.graphics.Color.rgb(46, 151, 225)
                    outlinePaint.strokeWidth = 3.5f
                })
            }
            if (currentLocation != null && currentLocation.first in -90.0..90.0 &&
                currentLocation.second in -180.0..180.0) {
                val here = GeoPoint(currentLocation.first, currentLocation.second)
                mapView.overlays.add(Marker(mapView).apply {
                    position = here
                    title = "La mia posizione"
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                })
                if (geoPoints.size < 2) viewPoints.add(here)
            }
            waypoints.forEachIndexed { index, stop ->
                val via = GeoPoint(stop.latitude, stop.longitude)
                mapView.overlays.add(Marker(mapView).apply {
                    position = via
                    title = "Tappa ${index + 1 + waypointNumberOffset}: ${stop.name}"
                    icon = waypointMarkerIcon(mapView, index + 1 + waypointNumberOffset)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                })
                if (geoPoints.size < 2) viewPoints.add(via)
            }
            // Road DNA markers are kept separate from the route and real
            // waypoints. A marker tap opens a preview; it never edits a route.
            roadDnaPois.take(60).forEach { poi ->
                if (poi.latitude.isFinite() && poi.longitude.isFinite() &&
                    poi.latitude in -90.0..90.0 && poi.longitude in -180.0..180.0) {
                    if (geoPoints.size < 2)
                        viewPoints.add(GeoPoint(poi.latitude, poi.longitude))
                    mapView.overlays.add(Marker(mapView).apply {
                        position = GeoPoint(poi.latitude, poi.longitude)
                        title = poi.name + if (poi.exactLocation) ""
                            else " (posizione indicativa)"
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                        setOnMarkerClickListener { _, _ ->
                            onRoadDnaPoiClick?.invoke(poi)
                            true
                        }
                    })
                }
            }
            roadsideProposal?.let { candidate ->
                mapView.overlays.add(Marker(mapView).apply {
                    position = GeoPoint(candidate.latitude, candidate.longitude)
                    title = "Punto stradale proposto · Road DNA"
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                })
            }
            if (destinationLocation != null && destinationLocation.first in -90.0..90.0 &&
                destinationLocation.second in -180.0..180.0) {
                val target = GeoPoint(destinationLocation.first, destinationLocation.second)
                mapView.overlays.add(Marker(mapView).apply {
                    position = target
                    title = "🏁 Arrivo"
                    icon = ContextCompat.getDrawable(mapView.context, R.drawable.ic_finish_flag)
                    setAnchor(9f / 48f, 45f / 48f)
                })
                if (geoPoints.size < 2) viewPoints.add(target)
            }
            // Access markers are inserted last, above nearby area pins.
            // osmdroid dispatches marker taps from the top of the stack.
            areaAccesses.take(20).forEach { poi ->
                if (poi.latitude in -90.0..90.0 &&
                    poi.longitude in -180.0..180.0) {
                    mapView.overlays.add(Marker(mapView).apply {
                        position = GeoPoint(poi.latitude, poi.longitude)
                        title = poi.name + " · " + poi.category
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                        setOnMarkerClickListener { _, _ ->
                            onAreaAccessClick?.invoke(poi)
                            true
                        }
                    })
                }
            }
            // Online tourist suggestions are rendered as selectable pins.
            // Keep this layer separate from offline areas and access candidates.
            onlineSuggestions.take(60).forEach { poi ->
                if (poi.latitude.isFinite() && poi.longitude.isFinite() &&
                    poi.latitude in -90.0..90.0 && poi.longitude in -180.0..180.0) {
                    if (geoPoints.size < 2)
                        viewPoints.add(GeoPoint(poi.latitude, poi.longitude))
                    mapView.overlays.add(Marker(mapView).apply {
                        position = GeoPoint(poi.latitude, poi.longitude)
                        title = poi.name + " · " + poi.source
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                        setOnMarkerClickListener { _, _ ->
                            onOnlineSuggestionClick?.invoke(poi)
                            true
                        }
                    })
                }
            }
            // Diagnostic locations only; never become selectable waypoints.
            speedPackMarkers.take(250).forEach { record ->
                if (record.latitude in -90.0..90.0 && record.longitude in -180.0..180.0) {
                    mapView.overlays.add(Marker(mapView).apply {
                        position = GeoPoint(record.latitude,record.longitude)
                        title = "Autovelox · " + record.status.label
                        snippet = record.source + " · " + record.recordId +
                            (if (record.way > 0) " · way " + record.way else " · senza associazione") +
                            " · km " + String.format(java.util.Locale.ITALY,"%.1f",record.chainageMeters/1000.0) +
                            (record.originalDistanceMeters?.let { " · distanza minima dalla rotta " + it.roundToInt() + " m" }
                                ?: " · distanza originale non misurata nel corridoio") +
                            (record.limitKph?.let { " · limite fonte " + it + " km/h" } ?: "") +
                            (if (record.candidateDetails.isNotBlank()) "\n" + record.candidateDetails else "")
                        icon = speedPackMarkerIcon(mapView,record.status)
                        setAnchor(Marker.ANCHOR_CENTER,Marker.ANCHOR_CENTER)
                    })
                }
            }
            // Draw selectable proposals last, above existing route/stop markers.
            choicePins.sortedBy { it.selected }.forEach { pin ->
                val place = pin.place
                if (place.latitude in -90.0..90.0 && place.longitude in -180.0..180.0) {
                    val point = GeoPoint(place.latitude, place.longitude)
                    viewPoints.add(point)
                    mapView.overlays.add(Marker(mapView).apply {
                        position = point
                        title = "${pin.number}. ${place.name}"
                        icon = choiceMarkerIcon(mapView, pin.number, pin.selected)
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                        setOnMarkerClickListener { _, _ ->
                            onChoicePinClick?.invoke(pin.number)
                            true
                        }
                    })
                }
            }
            if (lastFitKey[0] != routeFitKey) {
                lastFitKey[0] = routeFitKey
                val fitPoints = accessFocusPoints.ifEmpty { viewPoints }.distinctBy { it.latitude to it.longitude }
                if (fitPoints.size >= 2) {
                    val bounds = BoundingBox.fromGeoPoints(fitPoints)
                    mapView.post {
                        // If a newer preview replaced this one before the UI
                        // callback runs, never refit an obsolete route.
                        if (lastFitKey[0] == routeFitKey) {
                            mapView.zoomToBoundingBox(bounds, true, 64)
                        }
                    }
                } else if (fitPoints.size == 1) {
                    mapView.controller.setCenter(fitPoints.first())
                    mapView.controller.setZoom(15.0)
                }
            }
            mapView.invalidate()
        },
        modifier = modifier
    )
}

@Composable
fun MainMapView(
    currentLocation: Pair<Double, Double>?,
    destinationLocation: Pair<Double, Double>?,
    centerTrigger: Int,
    nightMode: Boolean = true,
    onMapLongPress: (Double, Double) -> Unit,
    onMapViewReady: (MapView) -> Unit,
    modifier: Modifier = Modifier
) {
    var mapViewInstance by remember { mutableStateOf<MapView?>(null) }
    BindMapViewLifecycle(mapViewInstance)

    LaunchedEffect(centerTrigger) {
        if (centerTrigger > 0 && mapViewInstance != null && currentLocation != null) {
            val point = GeoPoint(currentLocation.first, currentLocation.second)
            mapViewInstance?.controller?.animateTo(point)
            mapViewInstance?.controller?.setZoom(15.0)
        }
    }

    AndroidView(
        factory = { ctx ->
            Configuration.getInstance().userAgentValue = ctx.packageName
            MapView(ctx).apply {
                setTileSource(TileSourceFactory.MAPNIK)
                applyMapNightMode(this, nightMode)
                setMultiTouchControls(true)
                controller.setZoom(15.0)

                val startPoint = if (currentLocation != null && (currentLocation.first != 0.0 || currentLocation.second != 0.0)) {
                    GeoPoint(currentLocation.first, currentLocation.second)
                } else {
                    GeoPoint(41.9028, 12.4964) // Rome default
                }
                controller.setCenter(startPoint)

                val mapEventsReceiver = object : MapEventsReceiver {
                    override fun singleTapConfirmedHelper(p: GeoPoint?): Boolean = false

                    override fun longPressHelper(p: GeoPoint?): Boolean {
                        p?.let {
                            onMapLongPress(it.latitude, it.longitude)
                        }
                        return true
                    }
                }
                overlays.add(MapEventsOverlay(mapEventsReceiver))

                mapViewInstance = this
                onMapViewReady(this)
            }
        },
        update = { mapView ->
            applyMapNightMode(mapView, nightMode)
            mapViewInstance = mapView
            onMapViewReady(mapView)

            mapView.overlays.removeAll { it !is MapEventsOverlay }

            if (currentLocation != null && (currentLocation.first != 0.0 || currentLocation.second != 0.0)) {
                val locMarker = Marker(mapView).apply {
                    position = GeoPoint(currentLocation.first, currentLocation.second)
                    title = "La mia posizione"
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                }
                mapView.overlays.add(locMarker)
            }

            if (destinationLocation != null) {
                val destMarker = Marker(mapView).apply {
                    position = GeoPoint(destinationLocation.first, destinationLocation.second)
                    title = "🏁 Destinazione finale"
                    icon = ContextCompat.getDrawable(mapView.context, R.drawable.ic_finish_flag)
                    setAnchor(9f / 48f, 45f / 48f)
                }
                mapView.overlays.add(destMarker)
            }

            mapView.invalidate()
        },
        modifier = modifier
    )
}


fun extractGeoPoints(
    selectedRoute: RouteOption?,
    currentLocation: Pair<Double, Double>?,
    destination: PlaceSearchResult?
): List<GeoPoint> {
    val geoPoints = mutableListOf<GeoPoint>()

    if (selectedRoute != null) {
        val rawJson = selectedRoute.rawRouteJson
        val geomArray = rawJson.optJSONArray("geometry_gcj02")
            ?: rawJson.optJSONArray("polyline")
            ?: rawJson.optJSONArray("coordinates")

        if (geomArray != null) {
            for (i in 0 until geomArray.length()) {
                val item = geomArray.optJSONObject(i)
                if (item != null) {
                    val lat = item.optDouble("latitude_deg", item.optDouble("latitude", item.optDouble("lat", Double.NaN)))
                    val lon = item.optDouble("longitude_deg", item.optDouble("longitude", item.optDouble("lon", Double.NaN)))
                    if (!lat.isNaN() && !lon.isNaN()) {
                        geoPoints.add(GeoPoint(lat, lon))
                    }
                } else {
                    val coordArr = geomArray.optJSONArray(i)
                    if (coordArr != null && coordArr.length() >= 2) {
                        val lon = coordArr.optDouble(0, Double.NaN)
                        val lat = coordArr.optDouble(1, Double.NaN)
                        if (!lat.isNaN() && !lon.isNaN()) {
                            geoPoints.add(GeoPoint(lat, lon))
                        }
                    }
                }
            }
        }

        if (geoPoints.isEmpty()) {
            val stepsArr = rawJson.optJSONArray("steps") ?: rawJson.optJSONArray("maneuvers")
            if (stepsArr != null) {
                for (i in 0 until stepsArr.length()) {
                    val step = stepsArr.optJSONObject(i) ?: continue
                    val stepPoly = step.opt("polyline")
                    if (stepPoly is JSONArray) {
                        for (j in 0 until stepPoly.length()) {
                            val pt = stepPoly.optJSONObject(j) ?: continue
                            val lat = pt.optDouble("latitude_deg", pt.optDouble("latitude", pt.optDouble("lat", Double.NaN)))
                            val lon = pt.optDouble("longitude_deg", pt.optDouble("longitude", pt.optDouble("lon", Double.NaN)))
                            if (!lat.isNaN() && !lon.isNaN()) {
                                geoPoints.add(GeoPoint(lat, lon))
                            }
                        }
                    }
                }
            }
        }
    }

    // No synthetic straight line: a route exists only when Valhalla returned
    // road-following geometry. The map shows origin/destination markers separately.

    return geoPoints
}

@Composable
fun MapDownloadProgressBox(
    downloadStatus: String?,
    downloadProgress: Float,
    onCancelDownload: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MotoChatColors.Outline),
        colors = CardDefaults.cardColors(
            containerColor = MotoChatColors.SurfaceRaised
        ),
        modifier = modifier
            .fillMaxWidth()
            .padding(8.dp)
    ) {
        Column(modifier = Modifier.padding(12.dp).fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = downloadStatus ?: "Download in corso...",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "${(downloadProgress.coerceIn(0f, 1f) * 100).toInt()}%",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { downloadProgress.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = onCancelDownload,
                modifier = Modifier.align(Alignment.End)
            ) {
                Text("Annulla")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OfflineMapsDialog(
    savedMaps: List<SavedMapInfo>,
    photonInstalledBytes: Long,
    roadDnaInstalledBytes: Long = 0L,
    roadIndexBytes: Long = 0L,
    onImportRoadIndex: () -> Unit = {},
    speedPackBytes: Long = 0L,
    speedPackDiagnostic: Boolean = false,
    speedPackDeviceEnabled: Boolean = false,
    onSpeedPackDeviceEnabledChange: (Boolean) -> Unit = {},
    speedPackDiagnosticStatus: String = "Analisi disattivata",
    onSpeedPackDiagnosticChange: (Boolean) -> Unit = {},
    onImportSpeedPack: () -> Unit = {},
    elevationInstalledBytes: Long = 0L,
    onImportElevation: () -> Unit = {},
    onImportTourist: () -> Unit = {},
    photonImporting: Boolean,
    photonStatus: String?,
    onImportPhoton: () -> Unit,
    onDeletePhoton: () -> Unit,
    valhallaInstalledBytes: Long,
    valhallaImporting: Boolean,
    valhallaStatus: String?,
    isNavigating: Boolean,
    onImportValhalla: () -> Unit,
    onCancelValhalla: () -> Unit,
    onDeleteValhalla: () -> Unit,
    onDeleteMap: (String) -> Unit,
    onDeleteOpenFreeMap: (String?) -> Unit,
    managementBlockedReason: String? = null,
    onImportOsmPack: () -> Unit,
    onImportUnifiedPack: () -> Unit,
    downloadStatus: String? = null,
    downloadProgress: Float = 0f,
    isDownloadingMap: Boolean = false,
    onCancelDownload: () -> Unit = {},
    onDismiss: () -> Unit
) {
    var showAdvancedImports by remember { mutableStateOf(false) }
    val canManage = managementBlockedReason==null && !isDownloadingMap && !photonImporting && !valhallaImporting && !isNavigating
    val ofmTiles=savedMaps.filter { it.isOpenFreeMapCache }
    val otherMaps=savedMaps.filterNot { it.isOpenFreeMapCache }
    var cacheExpanded by remember { mutableStateOf(false) }
    var confirmCacheClear by remember { mutableStateOf(false) }
    if(confirmCacheClear) AlertDialog(
        onDismissRequest={confirmCacheClear=false},
        title={Text("Svuotare la cache OpenFreeMap?")},
        text={Text("Verranno eliminate solo le tile OpenFreeMap scaricate. I pacchetti MotoMap, Valhalla e gli altri dati offline restano intatti.")},
        confirmButton={TextButton(enabled=canManage,onClick={confirmCacheClear=false;onDeleteOpenFreeMap(null)}) { Text("Svuota cache") }},
        dismissButton={TextButton(onClick={confirmCacheClear=false}) { Text("Annulla") }}
    )
    val motoMapBytes = savedMaps.filter { it.isPackage }.sumOf { it.sizeBytes }
    val components = listOf(
        Triple("MotoMap", "Strade e contesto offline", motoMapBytes),
        Triple("Valhalla", "Grafo di routing", valhallaInstalledBytes),
        Triple("Photon", "Indirizzi e servizi", photonInstalledBytes),
        Triple("DEM", "Quote e profilo altimetrico", elevationInstalledBytes),
        Triple("DNA turistico", "Luoghi da scoprire", roadDnaInstalledBytes),
        Triple("DNA stradale", "Tratti curvi per Explorer", roadIndexBytes)
    )
    CenteredSettingsDialog(
        onDismissRequest = onDismiss,
        title = { Text("MotoPack · Mappe offline", style = MaterialTheme.typography.titleMedium) },
        text = {
            val packSummary: @Composable () -> Unit = {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MotoChatColors.SurfaceRaised
                    )
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("MOTOPACK V4 · ITALIA", style = MaterialTheme.typography.labelSmall,
                            color = MotoChatColors.Green)
                        Text("${components.count { it.third > 0L }}/6 componenti presenti",
                            style = MaterialTheme.typography.titleSmall)
                        components.forEach { (name, description, bytes) ->
                            Row(Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Column(Modifier.weight(1f)) {
                                    Text(name, style = MaterialTheme.typography.labelMedium)
                                    Text(description, style = MaterialTheme.typography.bodySmall,
                                        color = MotoChatColors.TextMuted)
                                }
                                Text(if (bytes > 0L) String.format("%.1f MiB", bytes / 1048576.0) else "Assente",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (bytes > 0L) MotoChatColors.Green else MotoChatColors.Warning)
                            }
                        }
                        Text("I componenti possono essere aggiornati anche singolarmente.",
                            style = MaterialTheme.typography.bodySmall, color = MotoChatColors.TextMuted)
                        Button(
                            onClick = onImportUnifiedPack,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                            enabled = canManage
                        ) {
                            Text("Importa MotoPack (.motopack)")
                        }
                        if (isDownloadingMap) {
                            MapDownloadProgressBox(
                                downloadStatus = downloadStatus,
                                downloadProgress = downloadProgress,
                                onCancelDownload = onCancelDownload
                            )
                        } else if (!downloadStatus.isNullOrBlank()) {
                            Text(downloadStatus, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

            }
            val packControls: @Composable () -> Unit = {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MotoChatColors.SurfaceRaised)
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("SPEEDPACK · ITALIA", style = MaterialTheme.typography.labelSmall,
                            color = MotoChatColors.Green)
                        Text(if (speedPackBytes > 0L)
                            String.format("Installato · %.1f MiB", speedPackBytes / 1048576.0)
                            else "Non installato", style = MaterialTheme.typography.titleSmall)
                        Text("Archivio sperimentale indipendente dal MotoPack. Solo postazioni potenziali.",
                            style = MaterialTheme.typography.bodySmall, color = MotoChatColors.TextMuted)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = speedPackDiagnostic,
                                onCheckedChange = onSpeedPackDiagnosticChange,
                                enabled = speedPackBytes > 0L || speedPackDiagnostic)
                            Text("Analisi sperimentale (senza avvisi)")
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = speedPackDeviceEnabled,
                                onCheckedChange = onSpeedPackDeviceEnabledChange,
                                enabled = speedPackDiagnostic && speedPackBytes > 0L)
                            Text("Avvisi sul display · solo Italia")
                        }
                        Text("Attivare solo in Italia. Solo rotta Valhalla offline con dati amministrativi IT verificati; non rileva apparecchi attivi.",
                            style = MaterialTheme.typography.bodySmall,color = MotoChatColors.TextMuted)
                        Text(speedPackDiagnosticStatus, style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = onImportSpeedPack, enabled = canManage,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text("Importa SpeedPack (.sqlite)")
                        }
                    }
                }

                MotoNluBundleCard()

                OutlinedButton(
                    onClick = { showAdvancedImports = !showAdvancedImports },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (showAdvancedImports) "Nascondi opzioni avanzate"
                        else "Opzioni avanzate · componenti separati")
                }
                if (showAdvancedImports) {
                    Text("Importazioni individuali", style = MaterialTheme.typography.titleSmall)
                    val imports = listOf(
                        Triple("MotoMap", "italy-v4.motomap.zip", onImportOsmPack),
                        Triple("Valhalla", "valhalla_tiles.tar / .tar.zst", onImportValhalla),
                        Triple("Photon", "photon-italy-v2.sqlite", onImportPhoton),
                        Triple("DEM", "elevation-italy.zip", onImportElevation),
                        Triple("DNA turistico", "tourist-italy-v1.sqlite", onImportTourist),
                        Triple("DNA stradale", "road-dna-italy.sqlite", onImportRoadIndex)
                    )
                    imports.forEach { (name, filename, action) ->
                        OutlinedButton(onClick = action, enabled = canManage,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                Text("Importa $name")
                                Text(filename, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    if (photonImporting || valhallaImporting) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    if (!photonStatus.isNullOrBlank())
                        Text(photonStatus, style = MaterialTheme.typography.bodySmall)
                    if (!valhallaStatus.isNullOrBlank())
                        Text(valhallaStatus, style = MaterialTheme.typography.bodySmall)
                    if (valhallaImporting && !isDownloadingMap) {
                        OutlinedButton(onClick = onCancelValhalla, modifier = Modifier.fillMaxWidth()) {
                            Text("Annulla importazione Valhalla")
                        }
                    }
                    if (photonInstalledBytes > 0L || valhallaInstalledBytes > 0L) {
                        HorizontalDivider()
                        Text("Rimozione componenti", style = MaterialTheme.typography.titleSmall)
                        if (photonInstalledBytes > 0L) {
                            OutlinedButton(onClick = onDeletePhoton, enabled = canManage,
                                modifier = Modifier.fillMaxWidth()) { Text("Elimina indice Photon") }
                        }
                        if (valhallaInstalledBytes > 0L) {
                            OutlinedButton(onClick = onDeleteValhalla, enabled = canManage,
                                modifier = Modifier.fillMaxWidth()) { Text("Rimuovi grafo Valhalla") }
                        }
                    }
                    Text("Dati © OpenStreetMap contributors — ODbL 1.0",
                        style = MaterialTheme.typography.labelSmall)

                HorizontalDivider()
                Text("Cache stradale OpenFreeMap", style=MaterialTheme.typography.titleSmall)
                Text("${ofmTiles.size} tile · "+String.format("%.2f MiB",ofmTiles.sumOf { it.sizeBytes }/(1024.0*1024.0)),
                    style=MaterialTheme.typography.bodySmall)
                if(!canManage) Text(managementBlockedReason ?: "Gestione sospesa durante navigazione, download o importazione.",
                    style=MaterialTheme.typography.bodySmall)
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick={cacheExpanded=!cacheExpanded},enabled=ofmTiles.isNotEmpty(),modifier=Modifier.weight(1f)) {
                        Text(if(cacheExpanded) "Nascondi tile" else "Mostra tile")
                    }
                    OutlinedButton(onClick={confirmCacheClear=true},enabled=canManage && ofmTiles.isNotEmpty(),modifier=Modifier.weight(1f)) {
                        Text("Svuota cache")
                    }
                }
                if(cacheExpanded) ofmTiles.forEach { tile ->
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(tile.fileName,style=MaterialTheme.typography.bodySmall)
                            Text("${tile.sizeBytes/1024} KiB",style=MaterialTheme.typography.labelSmall)
                        }
                        IconButton(onClick={onDeleteOpenFreeMap(tile.fileName)},enabled=canManage) {
                            Icon(Icons.Default.Delete,contentDescription="Elimina tile OpenFreeMap")
                        }
                    }
                }
                if (otherMaps.isNotEmpty()) {
                    Text("Altre mappe stradali salvate", style = MaterialTheme.typography.titleSmall)
                    otherMaps.forEach { mapInfo ->
                        val mbStr = String.format("%.2f MB", mapInfo.sizeBytes / (1024.0 * 1024.0))
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(mapInfo.fileName, style = MaterialTheme.typography.bodySmall)
                                Text(
                                    (if (mapInfo.isPackage) "Pacchetto ZIP importato" else "File mappa singolo") +
                                        " · " + mbStr,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = { onDeleteMap(mapInfo.fileName) },
                                enabled = canManage
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "Elimina mappa")
                            }
                        }
                        HorizontalDivider()
                    }
                }
                } // Advanced per-component controls
            }
            BoxWithConstraints(Modifier.fillMaxWidth().heightIn(max = 560.dp)) {
                if (maxWidth >= 480.dp && maxWidth > maxHeight) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp)) { packSummary() }
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp)) { packControls() }
                    }
                } else {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        packSummary()
                        packControls()
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Chiudi") }
        }
    )
}

@Composable
private fun NavigationOverflowMenuItems(
    onDismissMenu: () -> Unit,
    onOpenCoffee: () -> Unit,
    onOpenOfflineMaps: () -> Unit,
    onOpenAiTest: () -> Unit,
    onOpenRoadDnaKeys: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onExportDiagnostics: () -> Unit,
    onOpenInfo: () -> Unit,
    c7Enabled: Boolean,
    canSwitchNlu: Boolean,
    onNluModeChange: (Boolean) -> Unit
) {
    DropdownMenuItem(text = { Text("☕ Pausa caffè") },
        onClick = { onDismissMenu(); onOpenCoffee() })
    DropdownMenuItem(text = { Text("Mappe offline") },
        onClick = { onDismissMenu(); onOpenOfflineMaps() })
    DropdownMenuItem(text = { Text("AI Routing locale (Test)") },
        onClick = { onDismissMenu(); onOpenAiTest() })
    DropdownMenuItem(text = { Text(if(c7Enabled) "✓ C7b.4 sperimentale" else "C7b.4 sperimentale") },
        enabled = canSwitchNlu && !c7Enabled, onClick = { onDismissMenu(); onNluModeChange(true) })
    DropdownMenuItem(text = { Text(if(!c7Enabled) "✓ BERTino V7.2" else "BERTino V7.2") },
        enabled = canSwitchNlu && c7Enabled, onClick = { onDismissMenu(); onNluModeChange(false) })
    DropdownMenuItem(text = { Text("API Road DNA") },
        onClick = { onDismissMenu(); onOpenRoadDnaKeys() })
    DropdownMenuItem(text = { Text("Diagnostica e replay GPS") },
        onClick = { onDismissMenu(); onOpenDiagnostics() })
    DropdownMenuItem(text = { Text("Esporta diagnostica") },
        onClick = { onDismissMenu(); onExportDiagnostics() })
    DropdownMenuItem(text = { Text("Informazioni e licenze") },
        onClick = { onDismissMenu(); onOpenInfo() })
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun NavigationScreen(
    onSearch: (String) -> Unit,
    onCircularTour: (Int, Int) -> Unit = { _, _ -> },
    onRoadDnaExplorer: (Int, Int, ExplorerProfile, Boolean) -> Unit = { _, _, _, _ -> },
    onConnectRequest: () -> Unit,
    connectionState: String,
    coffeeTimeoutMinutes: Int = 10,
    onCoffeeTimeoutChange: (Int) -> Unit = {},
    isLoading: Boolean,
    searchResults: List<PlaceSearchResult>,
    routePreview: PlaceSearchResult?,
    routeOptions: List<RouteOption>,
    routeWaypoints: List<PlaceSearchResult> = emptyList(),
    pausedTour: TourSession? = null,
    onPauseTour: () -> Unit = {},
    nextWaypointToSkip: PlaceSearchResult? = null,
    onSkipNextWaypoint: () -> Unit = {},
    activeRouteOverview: com.motogps.android.viewmodel.ActiveRouteOverview? = null,
    activeItineraryDraft: com.motogps.android.viewmodel.ActiveItineraryDraft? = null,
    activeItineraryBusy: Boolean = false,
    activeItineraryError: String? = null,
    onOpenActiveItinerary: () -> Unit = {},
    onCloseActiveItinerary: () -> Unit = {},
    onAddActiveWaypoint: (PlaceSearchResult) -> Unit = {},
    onRemoveActiveWaypoint: (Int) -> Unit = {},
    onMoveActiveWaypoint: (Int, Int) -> Unit = { _, _ -> },
    onReplaceActiveDestination: (PlaceSearchResult) -> Unit = {},
    onApplyActiveItinerary: () -> Unit = {},
    smartStops: com.motogps.android.viewmodel.SmartStopUiState = com.motogps.android.viewmodel.SmartStopUiState(),
    onSmartStopSearch: (com.motogps.android.viewmodel.SmartStopRequest) -> Unit = {},
    onSmartStopSelect: (com.motogps.android.viewmodel.SmartStopCandidate) -> Unit = {},
    onSmartStopCancel: () -> Unit = {},
    onPreviewResumeTour: () -> Unit = {},
    onDiscardPausedTour: () -> Unit = {},
    circularMandatoryStops: List<PlaceSearchResult> = emptyList(),
    savedCircularTours: List<SavedCircularTour> = emptyList(),
    onSaveCircularTour: (String) -> Unit = {},
    onOpenSavedCircularTour: (SavedCircularTour, Boolean) -> Unit = { _, _ -> },
    onDeleteSavedCircularTour: (String) -> Unit = {},
    onAddCircularMandatoryStop: (PlaceSearchResult) -> Unit = {},
    onRemoveCircularMandatoryStop: (Int) -> Unit = {},
    onMoveCircularMandatoryStop: (Int, Int) -> Unit = { _, _ -> },
    waypointSearchResults: List<PlaceSearchResult> = emptyList(),
    waypointSearching: Boolean = false,
    waypointSearchError: String? = null,
    onSearchWaypoint: (String) -> Unit = {},
    onAddWaypoint: (PlaceSearchResult) -> Unit = {},
    onRemoveWaypoint: (Int) -> Unit = {},
    onMoveWaypoint: (Int, Int) -> Unit = { _, _ -> },
    selectedRouteIndex: Int,
    previewElevation: RoadDnaElevation? = null,
    previewElevationLoading: Boolean = false,
    onPreviewElevationRequest: () -> Unit = {},
    roadDnaSummary: RoadDnaSummary? = null,
    roadDnaLoading: Boolean = false,
    roadDnaError: String? = null,
    onRoadDnaAnalyze: () -> Unit = {},
    roadDnaOnline: RoadDnaOnlineResult? = null,
    roadDnaOnlineLoading: Boolean = false,
    roadDnaOnlineError: String? = null,
    roadDnaDetails: String? = null,
    roadDnaDetailsLoading: Boolean = false,
    onRoadDnaOnlineSearch: (String) -> Unit = {},
    onRoadDnaDetails: (RoadDnaOnlinePoi) -> Unit = {},
    roadDnaNearbyCenter: Pair<Double, Double>? = null,
    roadDnaZoneFocus: RoadDnaZoneFocus? = null,
    roadDnaZone: RoadDnaOnlineResult? = null,
    roadDnaZoneOffline: List<RoadDnaPoi> = emptyList(),
    roadDnaZoneLoading: Boolean = false,
    roadDnaZoneError: String? = null,
    onTouristZoneSearch: (Pair<Double, Double>?, Int, String, Boolean) -> Unit = { _, _, _, _ -> },
    onRoadDnaZoneSearch: (Double, Double, Int, String) -> Unit = { _, _, _, _ -> },
    onRoadDnaZoneClear: () -> Unit = {},
    onRoadDnaNearbySearch: (Int, String) -> Unit = { _, _ -> },
    roadDnaAreaAccesses: List<RoadDnaOnlinePoi> = emptyList(),
    roadDnaAreaAccessLoading: Boolean = false,
    roadDnaAreaAccessError: String? = null,
    onRoadDnaAreaAccessSearch: (RoadDnaPoi) -> Unit = {},
    onRoadDnaAreaAccessClear: () -> Unit = {},
    geoapifyConfigured: Boolean = false,
    opentripmapConfigured: Boolean = false,
    roadDnaKeyStatus: String? = null,
    roadDnaKeyBusy: Boolean = false,
    onSaveRoadDnaKey: (String, String) -> Unit = { _, _ -> },
    onDeleteRoadDnaKey: (String) -> Unit = {},
    onTestRoadDnaKey: (String) -> Unit = {},
    routingSource: String? = null,
    routePreviewError: String? = null,
    routeAccessIssue: RouteAccessIssue? = null,
    onSearchRouteAccesses: () -> Unit = {},
    onConfirmRouteAccess: (Boolean, RoadDnaOnlinePoi?) -> Unit = { _, _ -> },
    routePreferences: RoutePreferences = RoutePreferences(),
    defaultRoutePreferences: RoutePreferences = routePreferences,
    onRoutePreferencesChange: (RoutePreferences) -> Unit = {},
    isNavigating: Boolean = false,
    hasArrived: Boolean = false,
    localRenderFrame: kotlinx.coroutines.flow.StateFlow<com.motogps.android.viewmodel.LocalRenderFrame?>? = null,
    freeNavigation: Boolean = false,
    freeRenderFrame: kotlinx.coroutines.flow.StateFlow<com.motogps.android.viewmodel.LocalRenderFrame?>? = null,
    onStartFreeNavigation: () -> Unit = {},
    onStopFreeNavigation: () -> Unit = {},
    onDownloadFreeArea: (() -> Unit)? = null,
    currentLocation: Pair<Double, Double>? = null,
    savedMaps: List<SavedMapInfo> = emptyList(),
    photonInstalledBytes: Long = 0L,
    roadDnaInstalledBytes: Long = 0L,
    roadIndexBytes: Long = 0L,
    onImportRoadIndex: () -> Unit = {},
    speedPackBytes: Long = 0L,
    speedPackDiagnostic: Boolean = false,
    speedPackDeviceEnabled: Boolean = false,
    onSpeedPackDeviceEnabledChange: (Boolean) -> Unit = {},
    speedPackDiagnosticStatus: String = "Analisi disattivata",
    speedPackPreview: SpeedPackPreviewState = SpeedPackPreviewState(),
    onSpeedPackPreviewAnalyze: () -> Unit = {},
    onSpeedPackDiagnosticChange: (Boolean) -> Unit = {},
    onImportSpeedPack: () -> Unit = {},
    elevationInstalledBytes: Long = 0L,
    onImportElevation: () -> Unit = {},
    onImportTourist: () -> Unit = {},
    photonImporting: Boolean = false,
    photonStatus: String? = null,
    onImportPhoton: () -> Unit = {},
    onDeletePhoton: () -> Unit = {},
    valhallaInstalledBytes: Long = 0L,
    valhallaImporting: Boolean = false,
    valhallaStatus: String? = null,
    onImportValhalla: () -> Unit = {},
    onCancelValhalla: () -> Unit = {},
    onDeleteValhalla: () -> Unit = {},
    onRouteOptionSelect: (Int) -> Unit,
    onRouteSelected: (PlaceSearchResult) -> Unit,
    onStartNavigation: (PlaceSearchResult) -> Unit,
    onStopNavigation: () -> Unit = {},
    onBackToSearch: () -> Unit,
    onImportOsmPack: () -> Unit = {},
    onImportUnifiedPack: () -> Unit = {},
    onCorridorTileCount: suspend () -> Int = { 0 },
    onDownloadCorridor: () -> Unit = {},
    onDeleteMap: (String) -> Unit = {},
    onDeleteOpenFreeMap: (String?) -> Unit = {},
    downloadStatus: String? = null,
    downloadProgress: Float = 0f,
    isDownloadingMap: Boolean = false,
    onCancelDownload: () -> Unit = {},
    onRefreshMaps: () -> Unit = {},
    onExportDiagnostics: () -> Unit = {},
    onExportAndroidLogs: () -> Unit = {},
    displayProfileSupported: Boolean = false,
    displayIsolationSupported: Boolean = false,
    stationaryBenchSupported: Boolean = false,
    dualCoreSupported: Boolean = false,
    autoBenchmarkSupported: Boolean = false,
    displayProfileStatus: String = "Profilo non verificato",
    displayProfileMetrics: String = "",
    onDisplayProfileQuery: () -> Unit = {},
    onDisplayProfileApply: (Boolean, Boolean, Boolean) -> Unit = { _, _, _ -> },
    replayRecording: Boolean = false,
    diagnosticMode: Int = 0,
    renderModeRequested: Int = 0,
    onRenderModeRequested: (Int) -> Unit = {},
    onUnifiedDiagnosticModeChange: (Int) -> Unit = {},
    aiTestUiState: MotoAiTestUiState = MotoAiTestUiState(),
    c7RequiredStop: com.motogps.android.viewmodel.SmartStopRequest? = null,
    onAiNluModeChange: (Boolean) -> Unit = {},
    onAiStartVoiceSheet: (Boolean) -> Unit = { _ -> },
    onAiStopVoiceRecording: () -> Unit = {},
    onAiDismissVoiceSheet: () -> Unit = {},
    onAiVoiceChoice: (String, PlaceSearchResult?, Boolean) -> Unit = { _,_,_ -> },
    onAiRetryVoiceModelInit: (Boolean) -> Unit = { _ -> },
    onAiSelectPoiCandidate: (Int) -> Unit = {},
    onAiSelectRouteComparison: (Int) -> Unit = {},
    onAiInitialize: () -> Unit = {},
    onAiResetSession: () -> Unit = {},
    onAiPromptChange: (String) -> Unit = {},
    onAiSendPrompt: () -> Unit = {},
    onAiCancelInference: () -> Unit = {},
    onAiRefreshModel: () -> Unit = {},
    onAiToggleVoice: () -> Unit = {},
    onAiCancelVoice: () -> Unit = {},
    onAiAudioPermissionDenied: () -> Unit = {},
    onAiCheckWeather: () -> Unit = {},
    onAiApplyRouteIntent: (AiRouteIntent, AiDnaSelection?, PlaceSearchResult?, RouteComparisonOption?, com.motogps.android.ai.C7RouteContext?) -> Unit = { _, _, _, _, _ -> }
) {
    var showRoadDnaDialog by remember { mutableStateOf(false) }
    var showRoadDnaResults by remember { mutableStateOf(false) }
    var showAllRoadDnaPlaces by remember { mutableStateOf(false) }
    var selectedRoadDnaCategory by remember { mutableStateOf("consigliati") }
    var offlineRoadDnaCategory by remember { mutableStateOf("consigliati") }
    var showRoadDnaMap by remember { mutableStateOf(false) }
    var showSpeedPackMap by remember { mutableStateOf(false) }
    var speedPackMapFilter by remember { mutableStateOf<SpeedPackWayStatus?>(null) }
    var showOnlineSuggestionsMap by remember { mutableStateOf(false) }
    var showRoadDnaSearchParams by remember { mutableStateOf(false) }
    var showRoadDnaCenterPicker by remember { mutableStateOf(false) }
    var zonePickerMapRef by remember { mutableStateOf<MapView?>(null) }
    var zonePickerFitId by remember { mutableIntStateOf(0) }
    var zonePickedCenter by remember {
        mutableStateOf<Pair<Double, Double>?>(null)
    }
    var zoneMapMode by remember { mutableStateOf(false) }
    var nearbySearchMode by remember { mutableStateOf(false) }
    var zoneRadiusKm by remember { mutableIntStateOf(5) }
    var zoneCategoryId by remember { mutableStateOf("consigliati") }
    var zoneCategoryMenuExpanded by remember { mutableStateOf(false) }
    var zoneSearchStarted by remember { mutableStateOf(false) }
    // Increment ONLY when the user explicitly requests GPS recentering.
    // A map-centered search must keep the pan/zoom chosen by the user.
    var gpsMapRecenterId by remember { mutableIntStateOf(0) }
    var zoneMapRef by remember { mutableStateOf<MapView?>(null) }
    var selectedOnlineSuggestion by remember {
        mutableStateOf<RoadDnaOnlinePoi?>(null)
    }
    var selectedNearbyOffline by remember { mutableStateOf<RoadDnaPoi?>(null) }
    var onlineSuggestionsForMap by remember {
        mutableStateOf<List<RoadDnaOnlinePoi>>(emptyList())
    }
    var selectedOfflineRoadDnaPoi by remember { mutableStateOf<RoadDnaPoi?>(null) }
    var selectedOnlineRoadDnaAccess by remember {
        mutableStateOf<RoadDnaOnlinePoi?>(null)
    }
    var proposedRoadsideStop by remember {
        mutableStateOf<RoadDnaRoadsideCandidate?>(null)
    }
    var selectedRoadDnaPoi by remember { mutableStateOf<RoadDnaOnlinePoi?>(null) }
    // Road DNA describes the selected route; the elevation request remains
    // independent from tourist queries and is triggered only by its accordion.
    var altitudeExpanded by remember(routeOptions.getOrNull(selectedRouteIndex), isNavigating, showRoadDnaDialog) {
        mutableStateOf(false)
    }
    val selectedTerrain = remember(routeOptions, selectedRouteIndex, previewElevation) {
        routeOptions.getOrNull(selectedRouteIndex)?.let { option ->
            val terrain = RoadDnaTerrainAnalysis.analyze(option.rawRouteJson)
            if (previewElevation != null) terrain.copy(elevation = previewElevation)
            else terrain
        }
    }
    val roadDnaListScroll = rememberScrollState()
    val roadDnaResultsScroll = rememberLazyListState()
    LaunchedEffect(roadDnaOnline) {
        if (roadDnaOnline != null) showAllRoadDnaPlaces = false
    }
    LaunchedEffect(roadDnaOnline, showAllRoadDnaPlaces) {
        roadDnaResultsScroll.scrollToItem(0)
    }
    if (showRoadDnaDialog && selectedRoadDnaPoi != null) {
        val poi = selectedRoadDnaPoi!!
        CenteredSettingsDialog(
            onDismissRequest = { selectedRoadDnaPoi = null },
            title = { Text("Scheda ${poi.source}") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .heightIn(max = 430.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(poi.name, style = MaterialTheme.typography.titleMedium)
                    Text("Risultato da ${poi.source}",
                        style = MaterialTheme.typography.bodySmall)
                    when {
                        roadDnaDetailsLoading -> {
                            CircularProgressIndicator()
                            Text("Caricamento dettagli ${poi.source}…")
                        }
                        roadDnaDetails != null -> Text(roadDnaDetails)
                        else -> Text("Preparazione della scheda…")
                    }
                }
            },
            // Closing a place detail never dismisses or clears the parent
            // results list. Back/outside tap has the same behavior.
            confirmButton = {
                TextButton(onClick = { selectedRoadDnaPoi = null }) {
                    Text("Torna ai risultati")
                }
            }
        )
    }
    // Match the large, isolated Road DNA nearby-map presentation.
    if (showRoadDnaMap && roadDnaSummary != null && routePreview != null &&
        !isNavigating) {
        val selectedOption = routeOptions.getOrNull(selectedRouteIndex)
        val places = RoadDnaOfflineFilter.select(
            roadDnaSummary.places, offlineRoadDnaCategory)
        val previewGeometry = selectedOption?.let {
            com.motogps.android.viewmodel.RoadDnaAnalysis.geometry(it.rawRouteJson)
        } ?: emptyList()
        Dialog(
            onDismissRequest = {
                showRoadDnaMap = false
                selectedOfflineRoadDnaPoi = null
                selectedOnlineRoadDnaAccess = null
                proposedRoadsideStop = null
                onRoadDnaAreaAccessClear()
            },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(0.95f).fillMaxHeight(0.88f),
                shape = RoundedCornerShape(24.dp),
                color = MotoChatColors.Surface,
                border = BorderStroke(1.dp, MotoChatColors.Outline),
                tonalElevation = 0.dp
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Road DNA · percorso",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 16.dp))
                    Text("${places.size} luoghi · " +
                        RoadDnaCategories.get(offlineRoadDnaCategory).title,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 16.dp))
                    val dialogMap: @Composable (Modifier) -> Unit = { layoutModifier ->
                    Surface(
                        modifier = layoutModifier
                            .padding(horizontal = 10.dp),
                        shape = RoundedCornerShape(14.dp),
                        tonalElevation = 2.dp
                    ) {
                        Box(modifier = Modifier.padding(7.dp)
                            .clip(RoundedCornerShape(10.dp)).clipToBounds()) {
                    RouteMapView(
                        geoPoints = extractGeoPoints(selectedOption,
                            currentLocation, routePreview),
                        routeFitKey = "dna:" + (selectedOption?.id ?: ""),
                        nightMode = true,
                        waypoints = routeWaypoints,
                        // While viewing online access candidates, hide
                        // overlapping offline area pins: an area pin must never
                        // intercept an access tap and clear the Geoapify list.
                        roadDnaPois = if (roadDnaAreaAccesses.isNotEmpty())
                            emptyList() else places,
                        roadsideProposal = proposedRoadsideStop,
                        areaAccesses = roadDnaAreaAccesses,
                        onAreaAccessClick = {
                            // Do not dismiss the area or clear Geoapify results
                            // when selecting one of its online access pins.
                            selectedOnlineRoadDnaAccess = it
                            proposedRoadsideStop = null
                        },
                        onRoadDnaPoiClick = {
                            selectedOfflineRoadDnaPoi = it
                            selectedOnlineRoadDnaAccess = null
                            proposedRoadsideStop = null
                            onRoadDnaAreaAccessClear()
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                        }
                    }
                    }
                    val dialogDetails: @Composable (Modifier) -> Unit = { layoutModifier ->
                    Column(
                        modifier = layoutModifier
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (selectedOfflineRoadDnaPoi == null &&
                            selectedOnlineRoadDnaAccess == null) {
                            Text("Tocca un segnalino per vedere il luogo. " +
                                "Le aree OSM non sono ingressi verificati.",
                                style = MaterialTheme.typography.bodySmall)
                        }
                        if (selectedOnlineRoadDnaAccess != null &&
                            selectedOfflineRoadDnaPoi != null) {
                            TextButton(onClick = {
                                selectedOnlineRoadDnaAccess = null
                            }) { Text("Torna all'area selezionata") }
                        }
                    selectedOnlineRoadDnaAccess?.let { access ->
                        HorizontalDivider()
                        Text("Punto online selezionato: " + access.name +
                            " · " + access.category)
                        Text("Geoapify: posizione indicativa del servizio. " +
                            "Non garantisce ingresso, parcheggio moto né " +
                            "percorso pedonale fino alla destinazione.",
                            style = MaterialTheme.typography.bodySmall)
                        Button(onClick = {
                            onAddWaypoint(PlaceSearchResult(
                                name = access.name,
                                address = access.category +
                                    " · accesso al luogo non verificato",
                                displayArea = "Road DNA Geoapify",
                                latitude = access.latitude,
                                longitude = access.longitude
                            ))
                            showRoadDnaMap = false
                            selectedOnlineRoadDnaAccess = null
                            onRoadDnaAreaAccessClear()
                        }) { Text("Aggiungi punto online come tappa") }
                    }
                    selectedOfflineRoadDnaPoi?.takeIf {
                        selectedOnlineRoadDnaAccess == null
                    }?.let { poi ->
                        Text(poi.name + " · " + poi.category)
                        if (poi.exactLocation) {
                            Text("Posizione OSM puntuale. Valhalla deve poter " +
                                "calcolare una rotta raggiungibile.",
                                style = MaterialTheme.typography.bodySmall)
                            Button(onClick = {
                                onAddWaypoint(PlaceSearchResult(
                                    name = poi.name,
                                    address = poi.category,
                                    displayArea = "Road DNA offline",
                                    latitude = poi.latitude,
                                    longitude = poi.longitude
                                ))
                                showRoadDnaMap = false
                            }) { Text("Aggiungi come tappa") }
                        } else {
                            OutlinedButton(
                                enabled = geoapifyConfigured &&
                                    !roadDnaAreaAccessLoading,
                                onClick = {
                                    selectedOnlineRoadDnaAccess = null
                                    onRoadDnaAreaAccessSearch(poi)
                                }
                            ) { Text("Cerca accessi online") }
                            if (!geoapifyConfigured) {
                                Text("Per cercare parcheggi e punti informativi " +
                                    "configura Geoapify in API Road DNA.",
                                    style = MaterialTheme.typography.bodySmall)
                            }
                            if (roadDnaAreaAccessLoading) {
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth())
                            }
                            if (roadDnaAreaAccessError != null)
                                Text(roadDnaAreaAccessError,
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall)
                            if (roadDnaAreaAccesses.isNotEmpty()) {
                                TextButton(onClick = {
                                    selectedOnlineRoadDnaAccess = null
                                    onRoadDnaAreaAccessClear()
                                }) { Text("Torna ai luoghi Road DNA") }
                                Text("Risultati Geoapify entro 2,5 km dal " +
                                    "punto rappresentativo dell'area: parcheggi " +
                                    "e informazioni, non ingressi verificati.",
                                    style = MaterialTheme.typography.bodySmall)
                                roadDnaAreaAccesses.take(6).forEach { access ->
                                    TextButton(onClick = {
                                        selectedOnlineRoadDnaAccess = access
                                    }) {
                                        Text(access.name + " · " + access.category +
                                            " · " + access.distanceMeters + " m")
                                    }
                                }
                            }
                            val candidate = RoadDnaAreaAccess.candidate(
                                poi, previewGeometry)
                            if (candidate == null) {
                                Text("Nessun punto sulla rotta sufficientemente " +
                                    "vicino all'area. Per raggiungerla, scegli " +
                                    "manualmente una strada o un ingresso sulla mappa.",
                                    style = MaterialTheme.typography.bodySmall)
                            } else {
                                Text("Possibile sosta su strada motociclistica, " +
                                    "esterna all'area OSM e a circa " +
                                    "${candidate.distanceToAreaMeters} m dal suo " +
                                    "rettangolo geografico. NON è un parcheggio " +
                                    "né un ingresso verificato: l'eventuale " +
                                    "percorso a piedi non è calcolato.",
                                    style = MaterialTheme.typography.bodySmall)
                                if (proposedRoadsideStop != candidate) {
                                    OutlinedButton(onClick = {
                                        proposedRoadsideStop = candidate
                                    }) { Text("Mostra punto stradale proposto") }
                                } else {
                                    Text("Sosta stradale evidenziata sulla mappa. " +
                                        "Controlla accessibilità, sicurezza della fermata " +
                                        "e percorso pedonale prima di confermare.",
                                        style = MaterialTheme.typography.bodySmall)
                                    Button(onClick = {
                                        onAddWaypoint(RoadDnaAreaAccess.roadPlace(poi.name, candidate))
                                        showRoadDnaMap = false
                                        proposedRoadsideStop = null
                                    }) { Text("Conferma tappa stradale") }
                                }
                            }
                        }
                    }
                    }
                    }
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                        if (maxWidth > maxHeight && maxWidth >= 480.dp) {
                            AdaptiveTwoPane(Modifier.fillMaxSize(), primary = dialogMap,
                                secondary = { modifier, _ -> dialogDetails(modifier) })
                        } else {
                            val detailsHeight = minOf(210.dp, maxHeight * 0.42f)
                            Column(Modifier.fillMaxSize()) {
                                dialogMap(Modifier.weight(1f).fillMaxWidth())
                                dialogDetails(Modifier.fillMaxWidth().heightIn(max = detailsHeight))
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = {
                            showRoadDnaMap = false
                            showRoadDnaDialog = true
                            selectedOfflineRoadDnaPoi = null
                            selectedOnlineRoadDnaAccess = null
                            proposedRoadsideStop = null
                            onRoadDnaAreaAccessClear()
                        }) { Text("Torna a Road DNA") }
                    }
                }
            }
        }
    }

    // 1) Compact search panel: no vertical scrolling. The results map
    // action is pinned in AlertDialog's bottom bar.
    if (showRoadDnaSearchParams && !showRoadDnaCenterPicker && !isNavigating) {
        val zoneResultsReady = zoneSearchStarted &&
            (!roadDnaZoneLoading || roadDnaZoneOffline.isNotEmpty()) &&
            roadDnaZoneFocus != null &&
            roadDnaZoneFocus.radiusKm == zoneRadiusKm &&
            roadDnaZoneFocus.categoryId == zoneCategoryId &&
            (roadDnaZoneOffline.isNotEmpty() ||
                !roadDnaZone?.places.isNullOrEmpty())
        CenteredSettingsDialog(
            onDismissRequest = { showRoadDnaSearchParams = false },
            title = { Text("Road DNA", maxLines = 1) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text("Raggio: ${zoneRadiusKm} km",
                        style = MaterialTheme.typography.titleSmall)
                    Slider(
                        value = zoneRadiusKm.toFloat(),
                        onValueChange = { zoneRadiusKm = it.roundToInt().coerceIn(1, 20) },
                        valueRange = 1f..20f,
                        steps = 18
                    )
                    Box(modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { zoneCategoryMenuExpanded = true },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Categoria: " +
                                RoadDnaCategories.get(zoneCategoryId).title + " ▾",
                                maxLines = 1)
                        }
                        DropdownMenu(
                            expanded = zoneCategoryMenuExpanded,
                            onDismissRequest = { zoneCategoryMenuExpanded = false }
                        ) {
                            RoadDnaCategories.zoneOptions.forEach { category ->
                                DropdownMenuItem(
                                    text = { Text(category.title) },
                                    onClick = {
                                        zoneCategoryId = category.id
                                        zoneCategoryMenuExpanded = false
                                    }
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Button(
                            enabled = !roadDnaZoneLoading,
                            onClick = {
                                nearbySearchMode = true
                                zoneMapMode = true
                                zoneSearchStarted = true
                                selectedNearbyOffline = null
                                selectedOnlineSuggestion = null
                                selectedOnlineRoadDnaAccess = null
                                zonePickedCenter = null
                                gpsMapRecenterId++
                                onRoadDnaNearbySearch(zoneRadiusKm, zoneCategoryId)
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Intorno a me", maxLines = 1) }
                        OutlinedButton(
                            enabled = !roadDnaZoneLoading,
                            onClick = {
                                zonePickerMapRef = null
                                zonePickerFitId++
                                showRoadDnaCenterPicker = true
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Scegli zona", maxLines = 1) }
                    }
                    if (zonePickedCenter != null) {
                        Text(
                            "Zona: " + String.format(java.util.Locale.ITALY,
                                "%.4f, %.4f",
                                zonePickedCenter!!.first, zonePickedCenter!!.second),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1
                        )
                        TextButton(
                            enabled = !roadDnaZoneLoading,
                            onClick = {
                                val center = zonePickedCenter
                                if (center != null) {
                                    nearbySearchMode = false
                                    zoneMapMode = true
                                    zoneSearchStarted = true
                                    selectedNearbyOffline = null
                                    selectedOnlineSuggestion = null
                                    selectedOnlineRoadDnaAccess = null
                                    onRoadDnaZoneSearch(center.first, center.second,
                                        zoneRadiusKm, zoneCategoryId)
                                }
                            }
                        ) { Text("Riesegui nella zona scelta") }
                    }
                    if (roadDnaZoneLoading) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text("Ricerca in corso…",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    if (roadDnaZoneError != null) {
                        Text(roadDnaZoneError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 2)
                    }
                    if (zoneSearchStarted && (!roadDnaZoneLoading || roadDnaZoneOffline.isNotEmpty())) {
                        Text("${roadDnaZoneOffline.size} offline · " +
                            "${roadDnaZone?.places?.size ?: 0} online",
                            style = MaterialTheme.typography.bodySmall)
                        if (roadDnaZoneOffline.isEmpty() &&
                            roadDnaZone?.places.isNullOrEmpty() &&
                            roadDnaZoneError == null) {
                            Text("Nessun luogo trovato: cambia categoria o raggio.",
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2)
                        }
                    }
                    roadDnaZone?.takeIf { it.partial }?.let {
                        Text(it.message, style = MaterialTheme.typography.bodySmall)
                    }
                    val focus = roadDnaZoneFocus
                    if (focus != null &&
                        (focus.radiusKm != zoneRadiusKm ||
                            focus.categoryId != zoneCategoryId)) {
                        Text("Parametri cambiati: avvia una nuova ricerca.",
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1)
                    }
                }
            },
            confirmButton = {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextButton(onClick = { showRoadDnaSearchParams = false }) {
                        Text("Chiudi")
                    }
                    Button(
                        enabled = zoneResultsReady,
                        onClick = {
                            selectedOnlineSuggestion = null
                            selectedNearbyOffline = null
                            selectedOnlineRoadDnaAccess = null
                            zoneMapMode = true
                            zoneMapRef = null
                            showRoadDnaSearchParams = false
                            showOnlineSuggestionsMap = true
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Mostra sulla mappa", maxLines = 1) }
                }
            }
        )
    }

    // 2) Picker map — no tourist suggestions or search parameter controls.
    // The map's actual center at confirmation time becomes the query center.
    if (showRoadDnaCenterPicker && !isNavigating) {
        val selectedOption = routeOptions.getOrNull(selectedRouteIndex)
        val pickerCenter = zonePickedCenter ?:
            roadDnaZoneFocus?.let { it.latitude to it.longitude } ?:
            roadDnaNearbyCenter
        Dialog(
            onDismissRequest = {
                showRoadDnaCenterPicker = false
                zonePickerMapRef = null
            },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(0.95f).fillMaxHeight(0.84f),
                shape = RoundedCornerShape(24.dp),
                color = MotoChatColors.Surface,
                border = BorderStroke(1.dp, MotoChatColors.Outline),
                tonalElevation = 0.dp
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Scegli il centro della ricerca",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(horizontal = 18.dp))
                    Text("Sposta e ingrandisci la mappa. La ricerca partirà " +
                        "dal punto al centro dello schermo.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 18.dp))
                    Surface(
                        modifier = Modifier.fillMaxWidth().weight(1f)
                            .padding(horizontal = 10.dp),
                        shape = RoundedCornerShape(14.dp),
                        tonalElevation = 2.dp
                    ) {
                        Box(modifier = Modifier.padding(6.dp)
                            .clip(RoundedCornerShape(10.dp)).clipToBounds()) {
                            RouteMapView(
                                geoPoints = if (routePreview == null ||
                                    pickerCenter != null) emptyList()
                                    else extractGeoPoints(selectedOption,
                                        currentLocation, routePreview),
                                routeFitKey = "dna-center-picker:" +
                                    (selectedOption?.id ?: "gps") +
                                    ":session:" + zonePickerFitId,
                                nightMode = true,
                                currentLocation = pickerCenter,
                                onMapReady = { zonePickerMapRef = it },
                                modifier = Modifier.fillMaxSize()
                            )
                            Text("+", style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.align(Alignment.Center))
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = {
                            showRoadDnaCenterPicker = false
                            zonePickerMapRef = null
                        }) { Text("Indietro") }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            enabled = zonePickerMapRef != null &&
                                !roadDnaZoneLoading,
                            onClick = {
                                val center = zonePickerMapRef?.mapCenter
                                if (center != null) {
                                    zonePickedCenter = center.latitude to center.longitude
                                    nearbySearchMode = false
                                    zoneMapMode = true
                                    zoneSearchStarted = true
                                    selectedNearbyOffline = null
                                    selectedOnlineSuggestion = null
                                    selectedOnlineRoadDnaAccess = null
                                    showRoadDnaCenterPicker = false
                                    zonePickerMapRef = null
                                    onRoadDnaZoneSearch(center.latitude, center.longitude,
                                        zoneRadiusKm, zoneCategoryId)
                                }
                            }
                        ) { Text("Cerca qui") }
                    }
                }
            }
        }
    }

    // 3) Results map — large independent map, POI information and waypoint action only.
    if (showOnlineSuggestionsMap && !isNavigating) {
        val selectedOption = routeOptions.getOrNull(selectedRouteIndex)
        val shownSuggestions = if (zoneMapMode) roadDnaZone?.places.orEmpty()
            else onlineSuggestionsForMap
        val shownOffline = if (zoneMapMode) roadDnaZoneOffline else emptyList()
        LaunchedEffect(roadDnaZoneFocus, zoneMapRef, zoneMapMode) {
            val focus = roadDnaZoneFocus
            val map = zoneMapRef
            if (zoneMapMode && focus != null && map != null) {
                val deltaLat = focus.radiusKm * 1000.0 / 111195.0
                val deltaLon = focus.radiusKm * 1000.0 /
                    (111195.0 * kotlin.math.cos(Math.toRadians(focus.latitude))
                        .coerceAtLeast(0.02))
                val bounds = BoundingBox.fromGeoPoints(listOf(
                    GeoPoint((focus.latitude + deltaLat).coerceAtMost(90.0),
                        (focus.longitude - deltaLon).coerceAtLeast(-180.0)),
                    GeoPoint((focus.latitude - deltaLat).coerceAtLeast(-90.0),
                        (focus.longitude + deltaLon).coerceAtMost(180.0))
                ))
                map.post {
                    if (zoneMapRef === map) map.zoomToBoundingBox(bounds, true, 28)
                }
            }
        }
        Dialog(
            onDismissRequest = {
                zoneMapRef = null
                showOnlineSuggestionsMap = false
                if (zoneMapMode) showRoadDnaSearchParams = true
            },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(0.95f).fillMaxHeight(0.88f),
                shape = RoundedCornerShape(24.dp),
                color = MotoChatColors.Surface,
                border = BorderStroke(1.dp, MotoChatColors.Outline),
                tonalElevation = 0.dp
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(if (zoneMapMode) "Road DNA · luoghi nella zona"
                        else "Road DNA · suggerimenti lungo il percorso",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(horizontal = 16.dp))
                    Text(if (zoneMapMode)
                        "${shownOffline.size} offline · ${shownSuggestions.size} online"
                    else "${shownSuggestions.size} luoghi suggeriti",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp))
                    val dialogMap: @Composable (Modifier) -> Unit = { layoutModifier ->
                    Box(modifier = layoutModifier) {
                    if (routePreview != null || roadDnaNearbyCenter != null ||
                        (zoneMapMode && roadDnaZoneFocus != null)) {
                        Surface(
                            modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp),
                            shape = RoundedCornerShape(14.dp),
                            tonalElevation = 2.dp
                        ) {
                            Box(modifier = Modifier.padding(7.dp)
                                .clip(RoundedCornerShape(10.dp)).clipToBounds()) {
                        RouteMapView(
                        geoPoints = if (nearbySearchMode || routePreview == null)
                            emptyList()
                        else extractGeoPoints(selectedOption,
                            currentLocation, routePreview),
                        // Constant across map searches and provider responses.
                        // Only a new GPS-centered request may recenter the map.
                        routeFitKey = "dna-explore:" +
                            (selectedOption?.id ?: "no-route") +
                            ":gps-request:" + gpsMapRecenterId,
                        nightMode = true,
                        currentLocation = if (nearbySearchMode || routePreview == null)
                            roadDnaNearbyCenter else null,
                        waypoints = routeWaypoints,
                        roadDnaPois = if (roadDnaAreaAccesses.isNotEmpty())
                            emptyList() else shownOffline,
                        onRoadDnaPoiClick = {
                            selectedNearbyOffline = it
                            selectedOnlineSuggestion = null
                        },
                        areaAccesses = roadDnaAreaAccesses,
                        onAreaAccessClick = {
                            selectedOnlineRoadDnaAccess = it
                            selectedNearbyOffline = null
                            selectedOnlineSuggestion = null
                        },
                        onlineSuggestions = shownSuggestions,
                        onOnlineSuggestionClick = {
                            selectedOnlineSuggestion = it
                            selectedNearbyOffline = null
                        },
                        onMapReady = { zoneMapRef = it },
                        zoneFocus = if (zoneMapMode) roadDnaZoneFocus else null,
                        modifier = Modifier.fillMaxSize()
                        )
                            }
                        }
                    }

                    }
                    }
                    val dialogDetails: @Composable (Modifier) -> Unit = { layoutModifier ->
                    Column(
                        modifier = layoutModifier
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (selectedOnlineRoadDnaAccess == null &&
                            selectedNearbyOffline == null &&
                            selectedOnlineSuggestion == null) {
                            Text("Tocca un segnalino per vedere il luogo " +
                                "e scegliere una destinazione o una tappa.",
                                style = MaterialTheme.typography.bodySmall)
                        }
                    selectedOnlineRoadDnaAccess?.let { access ->
                        HorizontalDivider()
                        Text(access.name + " · " + access.category)
                        Button(onClick = {
                            val place = RoadDnaAreaAccess.onlinePlace(access)
                            if (routePreview == null) onRouteSelected(place)
                            else onAddWaypoint(place)
                            showOnlineSuggestionsMap = false
                            selectedOnlineRoadDnaAccess = null
                            onRoadDnaAreaAccessClear()
                            onRoadDnaZoneClear()
                        }) { Text(if (routePreview == null)
                            "Imposta come destinazione" else "Aggiungi come tappa") }
                    }
                    if (roadDnaAreaAccessLoading)
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    if (roadDnaAreaAccessError != null)
                        Text(roadDnaAreaAccessError,
                            style = MaterialTheme.typography.bodySmall)
                    selectedNearbyOffline?.let { poi ->
                        HorizontalDivider()
                        Text(poi.name + " · " + poi.category,
                            style = MaterialTheme.typography.titleSmall)
                        Text((if (poi.serviceCategory != null) "Photon POI offline" else "MotoPack offline") +
                            " · circa ${poi.distanceMeters} m dal centro della ricerca.",
                            style = MaterialTheme.typography.bodySmall)
                        if (poi.exactLocation || poi.serviceCategory != null) {
                            Text(if (poi.serviceCategory != null)
                                "Posizione del servizio indicativa, non un ingresso verificato; " +
                                    "Valhalla verificherà il percorso."
                            else "Il punto OSM non garantisce un accesso stradale; " +
                                "Valhalla verificherà il percorso.",
                                style = MaterialTheme.typography.bodySmall)
                            Button(onClick = {
                                val place = PlaceSearchResult(
                                    name = poi.name,
                                    address = poi.category + " · MotoPack",
                                    displayArea = if (poi.serviceCategory != null)
                                        "Photon POI offline" else "Road DNA offline",
                                    latitude = poi.latitude,
                                    longitude = poi.longitude,
                                    searchSource = if (poi.serviceCategory != null) "Photon POI" else "",
                                    photonKind = poi.serviceCategory.orEmpty()
                                )
                                if (routePreview == null) onRouteSelected(place)
                                else onAddWaypoint(place)
                                showOnlineSuggestionsMap = false
                                selectedNearbyOffline = null
                                showRoadDnaDialog = false
                                showRoadDnaResults = false
                                onRoadDnaZoneClear()
                            }) { Text(if (routePreview == null)
                                "Imposta come destinazione" else "Aggiungi come tappa") }
                        } else {
                            Text("Area OSM: il punto è rappresentativo, NON " +
                                "un ingresso o un parcheggio verificato. " +
                                "Non si può usare direttamente come destinazione.",
                                style = MaterialTheme.typography.bodySmall)
                            if (geoapifyConfigured) {
                                OutlinedButton(onClick = {
                                    onRoadDnaAreaAccessSearch(poi)
                                }) { Text("Cerca parcheggi e punti informativi online") }
                            }
                        }
                    }
                    selectedOnlineSuggestion?.let { poi ->
                        HorizontalDivider()
                        Text(poi.name, style = MaterialTheme.typography.titleSmall)
                        Text("${poi.source} · ${poi.category} · circa " +
                            "${poi.distanceMeters} m " +
                            if (zoneMapMode) "dal centro della zona"
                            else "dalla rotta",
                            style = MaterialTheme.typography.bodySmall)
                        val area = listOf("spiagge", "lago").any {
                            RoadDnaCategories.matches(it, poi)
                        } || "natural.water.inland" in poi.categoryTags
                        if (area) {
                            Text("Punto indicativo dell'area. Scegli un accesso stradale.",
                                style = MaterialTheme.typography.bodySmall)
                            if (geoapifyConfigured) {
                                OutlinedButton(onClick = {
                                    onRoadDnaAreaAccessSearch(RoadDnaPoi(poi.name, poi.category,
                                        true, poi.distanceMeters, poi.latitude, poi.longitude))
                                }) { Text("Cerca parcheggi e punti informativi online") }
                            }
                        } else {
                            Text(if (routePreview == null)
                                "Posizione online indicativa: verifica l'accesso " +
                                    "stradale. Il punto scelto diventerà una destinazione " +
                                    "e Valhalla calcolerà il percorso."
                                else "Posizione online indicativa: verifica " +
                                    "l'accesso motociclistico prima di aggiungere la tappa.",
                                style = MaterialTheme.typography.bodySmall)
                            Button(onClick = {
                                val place = PlaceSearchResult(
                                    name = poi.name,
                                    address = poi.category + " · " + poi.source,
                                    displayArea = "Road DNA online",
                                    latitude = poi.latitude,
                                    longitude = poi.longitude
                                )
                                if (routePreview == null) onRouteSelected(place)
                                else onAddWaypoint(place)
                                showOnlineSuggestionsMap = false
                                selectedOnlineSuggestion = null
                                showRoadDnaResults = false
                                showRoadDnaDialog = false
                                onRoadDnaZoneClear()
                            }) { Text(if (routePreview == null)
                                "Imposta come destinazione" else "Aggiungi come tappa") }
                        }
                    }

                    }
                    }
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                        if (maxWidth > maxHeight && maxWidth >= 480.dp) {
                            AdaptiveTwoPane(Modifier.fillMaxSize(), primary = dialogMap,
                                secondary = { modifier, _ -> dialogDetails(modifier) })
                        } else {
                            val detailsHeight = minOf(176.dp, maxHeight * 0.42f)
                            Column(Modifier.fillMaxSize()) {
                                dialogMap(Modifier.weight(1f).fillMaxWidth())
                                dialogDetails(Modifier.fillMaxWidth().heightIn(max = detailsHeight))
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.End
                    ) {
                        if (zoneMapMode) {
                            TextButton(onClick = {
                                zoneMapRef = null
                                showOnlineSuggestionsMap = false
                                showRoadDnaSearchParams = true
                            }) { Text("Nuova ricerca") }
                        } else {
                            TextButton(onClick = {
                                zoneMapRef = null
                                showOnlineSuggestionsMap = false
                            }) { Text("Torna ai risultati") }
                        }
                    }
                }
            }
        }
    }

    // One dialog at a time: overview -> results -> selected-place details.
    if (showRoadDnaDialog && showRoadDnaResults && selectedRoadDnaPoi == null &&
        !showOnlineSuggestionsMap) {
        CenteredSettingsDialog(
            onDismissRequest = { showRoadDnaResults = false },
            title = { Text("Luoghi lungo il percorso") },
            text = {
                when {
                    roadDnaOnlineLoading -> Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator()
                        Text("Ricerca turistica in corso…")
                    }
                    roadDnaOnlineError != null ->
                        Text(roadDnaOnlineError, color = MaterialTheme.colorScheme.error)
                    roadDnaOnline == null -> Text("Preparazione dei risultati…")
                    else -> Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val places = roadDnaOnline.places
                        val recommended = RoadDnaOnline.recommendedPlaces(places)
                        val scopedCategory = roadDnaOnline.categoryId != "consigliati"
                        val visiblePlaces = if (scopedCategory || showAllRoadDnaPlaces)
                            places else recommended.take(15)
                        val categoryTitle = RoadDnaCategories.get(roadDnaOnline.categoryId).title
                        Text("${places.size} luoghi · ${categoryTitle}",
                            style = MaterialTheme.typography.titleSmall)
                        if (!scopedCategory) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = !showAllRoadDnaPlaces,
                                    onClick = { showAllRoadDnaPlaces = false },
                                    label = { Text("Consigliati") }
                                )
                                FilterChip(
                                    selected = showAllRoadDnaPlaces,
                                    onClick = { showAllRoadDnaPlaces = true },
                                    label = { Text("Tutti") }
                                )
                            }
                            Text(
                                if (showAllRoadDnaPlaces)
                                    "Elenco completo, inclusi monumenti minori."
                                else "${recommended.size} di interesse per la moto; massimo 15.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        } else {
                            Text("Sono mostrati solo i luoghi della categoria scelta.",
                                style = MaterialTheme.typography.bodySmall)
                        }
                        Text(
                            "Geoapify ${places.count { it.source == "Geoapify" }}" +
                                " · OpenTripMap ${places.count { it.source == "OpenTripMap" }}",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(roadDnaOnline.message,
                            style = MaterialTheme.typography.bodySmall)
                        if (visiblePlaces.isNotEmpty()) {
                            OutlinedButton(
                                onClick = {
                                    onlineSuggestionsForMap = visiblePlaces.take(60)
                                    selectedOnlineSuggestion = null
                                    selectedNearbyOffline = null
                                    selectedOnlineRoadDnaAccess = null
                                    onRoadDnaAreaAccessClear()
                                    zoneMapMode = false
                                    nearbySearchMode = false
                                    zoneSearchStarted = false
                                    zoneCategoryId = roadDnaOnline.categoryId
                                    zoneMapRef = null
                                    showRoadDnaSearchParams = false
                                    showRoadDnaCenterPicker = false
                                    showOnlineSuggestionsMap = true
                                },
                                enabled = !isNavigating
                            ) { Text("Mostra suggerimenti sulla mappa") }
                        }
                        if (places.isEmpty()) {
                            Text("Nessun luogo turistico trovato lungo il percorso.")
                        } else if (visiblePlaces.isEmpty()) {
                            Text(if (scopedCategory)
                                "Nessun luogo di questa categoria nel tratto esaminato."
                            else "Nessuna tappa particolarmente interessante. " +
                                "Tocca Tutti per consultare anche i luoghi minori.")
                        } else {
                            if (!showAllRoadDnaPlaces && recommended.size > 15) {
                                Text("Mostrati i 15 consigliati più rilevanti.",
                                    style = MaterialTheme.typography.labelSmall)
                            }
                            LazyColumn(
                                state = roadDnaResultsScroll,
                                modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                itemsIndexed(visiblePlaces) { index, poi ->
                                    Column {
                                        Text("${index + 1}. ${poi.name}",
                                            style = MaterialTheme.typography.titleSmall)
                                        Text("${poi.source} · ${poi.category} · " +
                                            "circa ${poi.distanceMeters} m dalla rotta",
                                            style = MaterialTheme.typography.bodySmall)
                                        val detailsAvailable = when (poi.source) {
                                            "Geoapify" ->
                                                geoapifyConfigured && poi.geoPlaceId != null
                                            "OpenTripMap" ->
                                                opentripmapConfigured && poi.xid != null
                                            else -> false
                                        }
                                        if (detailsAvailable) {
                                            TextButton(onClick = {
                                                selectedRoadDnaPoi = poi
                                                onRoadDnaDetails(poi)
                                            }) { Text("Dettagli ${poi.source}") }
                                        } else {
                                            Text("Scheda dettagli non disponibile",
                                                style = MaterialTheme.typography.labelSmall)
                                        }
                                        HorizontalDivider()
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showRoadDnaResults = false }) {
                    Text("Torna a Road DNA")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showRoadDnaResults = false
                    showRoadDnaDialog = false
                }) { Text("Chiudi") }
            }
        )
    }
    val speedPackSelectedOption = routeOptions.getOrNull(selectedRouteIndex)
    val speedPackReport = speedPackPreview.report?.takeIf { it.routeId == speedPackSelectedOption?.id }
    LaunchedEffect(showRoadDnaDialog, speedPackDiagnostic, speedPackBytes,
        speedPackSelectedOption?.id, isNavigating, isLoading) {
        if (showRoadDnaDialog && speedPackDiagnostic && speedPackBytes > 0L &&
            speedPackSelectedOption != null && !isNavigating && !isLoading &&
            speedPackReport == null && !speedPackPreview.loading) {
            onSpeedPackPreviewAnalyze()
        }
        if (!speedPackDiagnostic || speedPackSelectedOption == null || isNavigating)
            showSpeedPackMap = false
    }
    if (showSpeedPackMap && speedPackDiagnostic && speedPackReport != null &&
        speedPackSelectedOption != null && !isNavigating) {
        val filtered = remember(speedPackReport, speedPackMapFilter) {
            speedPackReport.markers.filter {
                speedPackMapFilter == null || it.status == speedPackMapFilter
            }.sortedWith(compareBy<SpeedPackPreviewMarker> {
                it.originalDistanceMeters ?: Double.POSITIVE_INFINITY
            }.thenBy { it.chainageMeters })
        }
        var page by remember(speedPackReport, speedPackMapFilter) { mutableStateOf(0) }
        val pageSize = 250
        val lastPage = ((filtered.size - 1).coerceAtLeast(0)) / pageSize
        val pageItems = filtered.drop(page * pageSize).take(pageSize)
        Dialog(onDismissRequest = { showSpeedPackMap = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(modifier = Modifier.fillMaxWidth(0.95f).fillMaxHeight(0.88f),
                shape = RoundedCornerShape(24.dp), color = MotoChatColors.Surface) {
                Column(Modifier.fillMaxSize().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Road DNA · Controlli di velocità", style = MaterialTheme.typography.titleMedium)
                    Text("Posizioni originali delle fonti · solo diagnostica", style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = speedPackMapFilter == null,
                            onClick = { speedPackMapFilter = null }, label = { Text("Tutti") })
                        SpeedPackWayStatus.entries.forEach { status ->
                            FilterChip(selected = speedPackMapFilter == status,
                                onClick = { speedPackMapFilter = status },
                                label = { Text(status.label) })
                        }
                    }
                    Text("${pageItems.size} di ${filtered.size} record/passaggi · distanza crescente",
                        style = MaterialTheme.typography.bodySmall)
                    if (lastPage > 0) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton(onClick = { page-- }, enabled = page > 0) { Text("Precedenti") }
                            Text("${page + 1}/${lastPage + 1}")
                            TextButton(onClick = { page++ }, enabled = page < lastPage) { Text("Successivi") }
                        }
                    }
                    RouteMapView(
                        geoPoints = extractGeoPoints(speedPackSelectedOption,currentLocation,routePreview),
                        routeFitKey = "speedpack:" + speedPackSelectedOption.id,
                        nightMode = true,
                        speedPackMarkers = pageItems,
                        modifier = Modifier.fillMaxWidth().weight(1f)
                    )
                    Text("Ambra: way coincidente · rosso: diversa · grigio: non verificata · blu: solo vicinanza entro 500 m; confronto way entro 50 m. " +
                        "OSM e MapAtlas possono rappresentare la stessa postazione.",
                        style = MaterialTheme.typography.labelSmall)
                    Text("Dati © OpenStreetMap contributors · ODbL; MapAtlas / MapMetrics · CC BY 4.0 (snapshot 2024).",
                        style = MaterialTheme.typography.labelSmall)
                    OutlinedButton(onClick = { showSpeedPackMap = false },
                        modifier = Modifier.fillMaxWidth()) { Text("Chiudi mappa") }
                }
            }
        }
    }
    if (showRoadDnaDialog && !showRoadDnaResults && !showSpeedPackMap &&
        selectedRoadDnaPoi == null && !showOnlineSuggestionsMap) {
        CenteredSettingsDialog(
            onDismissRequest = { showRoadDnaDialog = false },
            title = { Text("Road DNA") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .heightIn(max = 430.dp).verticalScroll(roadDnaListScroll),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (selectedTerrain != null && !isNavigating) {
                        RoadDnaTerrainPanel(selectedTerrain)
                        RoadDnaElevationSection(
                            elevation = selectedTerrain.elevation,
                            loading = previewElevationLoading,
                            expanded = altitudeExpanded,
                            onToggle = {
                                altitudeExpanded = !altitudeExpanded
                                if (altitudeExpanded && selectedTerrain.elevation == null) {
                                    onPreviewElevationRequest()
                                }
                            }
                        )
                        HorizontalDivider(color = MotoChatColors.Outline)
                    }
                    if (!isNavigating && speedPackSelectedOption != null) {
                        Text("Controlli di velocità", style = MaterialTheme.typography.titleMedium)
                        if (speedPackBytes <= 0L) {
                            Text("SpeedPack non installato. Importalo in Mappe offline.")
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = speedPackDiagnostic,
                                    onCheckedChange = onSpeedPackDiagnosticChange)
                                Text("Analisi sperimentale (senza avvisi)")
                            }
                            if (speedPackDiagnostic) {
                                when {
                                    speedPackPreview.loading -> {
                                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                        Text("Analisi SpeedPack in corso…")
                                    }
                                    speedPackPreview.error != null -> Text(speedPackPreview.error,
                                        color = MaterialTheme.colorScheme.error)
                                    speedPackReport != null -> {
                                        Text("Corridoio diagnostico ±500 m · ${speedPackReport.rawWithinCorridor} di ${speedPackReport.rawScanned} record originali",
                                            style = MaterialTheme.typography.bodySmall)
                                        Text("${speedPackReport.markers.size - speedPackReport.nearbyOnly} record con way candidate · ${speedPackReport.nearbyOnly} solo vicinanza")
                                        Text("Way coincidenti: ${speedPackReport.coincident} · diverse: ${speedPackReport.different} · non verificate: ${speedPackReport.unverified}",
                                            style = MaterialTheme.typography.bodySmall)
                                        Text("Avvisi potenziali: ${speedPackReport.alertCount} · coppie OSM–MapAtlas unite: ${speedPackReport.mergedPairs}",
                                            style = MaterialTheme.typography.bodySmall)
                                        Text("Idonei al display (admin IT): ${speedPackReport.italyVerifiedAlerts} · ambra: direzione non esclude.",
                                            style = MaterialTheme.typography.bodySmall)
                                        if (speedPackReport.markers.isNotEmpty()) {
                                            OutlinedButton(onClick = {
                                                speedPackMapFilter = null
                                                showSpeedPackMap = true
                                            }, modifier = Modifier.fillMaxWidth()) {
                                                Text("Mostra controlli sulla mappa")
                                            }
                                        } else Text("Nessun record individuato con i criteri attuali, nemmeno entro 500 m.")
                                        if (!speedPackReport.offline)
                                            Text("Percorso online: confronto geometrico soltanto.",
                                                style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                OutlinedButton(onClick = onSpeedPackPreviewAnalyze,
                                    enabled = !speedPackPreview.loading && !isLoading,
                                    modifier = Modifier.fillMaxWidth()) { Text("Ricalcola analisi SpeedPack") }
                                Text("I marker blu sono record senza confronto way; entro 50 m vengono esaminate tutte le way candidate, anche ambigue. La coincidenza riguarda solo l’ID, non direzione, attività o limite. Nessun avviso; Tutor esclusi.",
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        HorizontalDivider(color = MotoChatColors.Outline)
                    }
                    if (roadDnaLoading) {
                        CircularProgressIndicator()
                        Text("Ricerca dei luoghi lungo la rotta Valhalla…")
                    } else if (roadDnaError != null) {
                        Text(roadDnaError, color = MaterialTheme.colorScheme.error)
                    } else if (roadDnaSummary != null) {
                        Text("Geometria: " + roadDnaSummary.routeVertices +
                            " vertici Valhalla", style = MaterialTheme.typography.bodySmall)
                        HorizontalDivider()
                        Text("Da scoprire", style = MaterialTheme.typography.titleMedium)
                        Text("Categoria offline", style = MaterialTheme.typography.titleSmall)
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            RoadDnaCategories.options.forEach { category ->
                                FilterChip(
                                    selected = offlineRoadDnaCategory == category.id,
                                    onClick = { offlineRoadDnaCategory = category.id },
                                    label = { Text(category.title) }
                                )
                            }
                        }
                        if (!roadDnaSummary.indexAvailable) {
                            Text("Indice turistico Road DNA non installato. " +
                                "Importa il MotoPack v4 con Road DNA e quote DEM.")
                        } else {
                            // Counts remain available for diagnostics, but the
                            // user-facing dialog opens directly on curated POIs.
                            val offlinePlaces = RoadDnaOfflineFilter.select(
                                roadDnaSummary.places, offlineRoadDnaCategory)
                            Text(
                                if (offlineRoadDnaCategory == "consigliati")
                                    "Consigliati lungo il percorso"
                                else "Luoghi della categoria selezionata",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text("${offlinePlaces.size} luoghi selezionati",
                                style = MaterialTheme.typography.bodySmall)
                            if (offlineRoadDnaCategory in listOf(
                                    "ristoranti", "hotel", "divertimenti")) {
                                Text(if (offlineRoadDnaCategory == "divertimenti")
                                    "Divertimenti non è ancora indicizzato offline; usa Cerca online."
                                else "Ristoranti e hotel sono nell'indice Photon offline. " +
                                    "Usa Intorno a me o Cerca in questa zona; " +
                                    "per il corridoio della rotta usa Cerca online.")
                            } else if (offlinePlaces.isEmpty()) {
                                Text("Nessun luogo della categoria individuato lungo questa rotta.")
                            } else {
                                // Keep the overview compact, just like nearby search:
                                // inspect individual POIs on the dedicated map.
                                OutlinedButton(onClick = {
                                    selectedOfflineRoadDnaPoi = null
                                    selectedOnlineRoadDnaAccess = null
                                    proposedRoadsideStop = null
                                    onRoadDnaAreaAccessClear()
                                    showRoadDnaMap = true
                                    showRoadDnaDialog = false
                                }, enabled = !isNavigating) {
                                    Text("Mostra luoghi sulla mappa")
                                }
                            }
                            Text("Le aree OSM hanno posizioni indicative: " +
                                "il loro accesso stradale non è verificato.",
                                style = MaterialTheme.typography.bodySmall)
                            Text("Dati © OpenStreetMap contributors · ODbL 1.0",
                                style = MaterialTheme.typography.labelSmall)
                        }
                    } else {
                        Text("Seleziona un itinerario Valhalla da analizzare.")
                    }
                    HorizontalDivider()
                    Text("Ricerca turistica online", style = MaterialTheme.typography.titleMedium)
                    OutlinedButton(
                        enabled = !isNavigating && !isLoading,
                        onClick = {
                            showRoadDnaDialog = false
                            showRoadDnaResults = false
                            zoneMapMode = true
                            nearbySearchMode = true
                            zoneSearchStarted = true
                            onlineSuggestionsForMap = emptyList()
                            selectedOnlineSuggestion = null
                            selectedNearbyOffline = null
                            selectedOnlineRoadDnaAccess = null
                            zoneMapRef = null
                            onRoadDnaZoneClear()
                            showOnlineSuggestionsMap = false
                            showRoadDnaCenterPicker = false
                            showRoadDnaSearchParams = true
                            zonePickedCenter = null
                            gpsMapRecenterId++
                            onRoadDnaNearbySearch(zoneRadiusKm, zoneCategoryId)
                        }
                    ) { Text("Cerca intorno a me · GPS") }
                    OutlinedButton(
                        enabled = !isNavigating,
                        onClick = {
                            showRoadDnaDialog = false
                            showRoadDnaResults = false
                            zoneMapMode = true
                            nearbySearchMode = false
                            zoneSearchStarted = false
                            zonePickedCenter = null
                            onlineSuggestionsForMap = emptyList()
                            selectedOnlineSuggestion = null
                            zoneMapRef = null
                            onRoadDnaZoneClear()
                            showOnlineSuggestionsMap = false
                            showRoadDnaSearchParams = true
                            zonePickerMapRef = null
                            zonePickerFitId++
                            showRoadDnaCenterPicker = true
                        }
                    ) { Text("Cerca in questa zona · mappa") }
                    Text("Solo premendo Cerca online: il percorso viene inviato a Geoapify " +
                        "per cercare luoghi entro 2 km. OpenTripMap riceve fino a 5 punti " +
                        "campione lungo la rotta. Distanze in linea d'aria, non deviazioni " +
                        "stradali; risultati non esaustivi.",
                        style = MaterialTheme.typography.bodySmall)
                    Text("Che cosa vuoi scoprire?",
                        style = MaterialTheme.typography.titleSmall)
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        RoadDnaCategories.options.forEach { category ->
                            FilterChip(
                                selected = selectedRoadDnaCategory == category.id,
                                onClick = { selectedRoadDnaCategory = category.id },
                                label = { Text(category.title) }
                            )
                        }
                    }
                    val selectedCategoryRequiresGeo =
                        !RoadDnaCategories.usesOpenTripMap(selectedRoadDnaCategory)
                    if (selectedCategoryRequiresGeo && !geoapifyConfigured) {
                        Text("Questa categoria richiede la chiave Geoapify. " +
                            "Configurarla in ⋮ → API Road DNA.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    if (!geoapifyConfigured && !opentripmapConfigured) {
                        Text("Nessuna chiave configurata. Apri ⋮ → API Road DNA.")
                    } else {
                        Button(
                            onClick = {
                                showAllRoadDnaPlaces = false
                                showRoadDnaResults = true
                                onRoadDnaOnlineSearch(selectedRoadDnaCategory)
                            },
                            enabled = !roadDnaOnlineLoading && !isNavigating &&
                                (!selectedCategoryRequiresGeo || geoapifyConfigured) &&
                                routeOptions.getOrNull(selectedRouteIndex) != null
                        ) { Text("Cerca online (su richiesta)") }
                    }
                    if (roadDnaOnlineLoading) {
                        CircularProgressIndicator()
                        Text("Ricerca online in corso…")
                    }
                    if (roadDnaOnlineError != null)
                        Text(roadDnaOnlineError, color = MaterialTheme.colorScheme.error)
                    if (roadDnaOnline != null) {
                        val count = roadDnaOnline.places.size
                        val previousCategory = RoadDnaCategories.get(roadDnaOnline.categoryId)
                        Text("${count} luoghi della ricerca ${previousCategory.title}.",
                            style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = { showRoadDnaResults = true }) {
                            Text("Apri risultati (${count})")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showRoadDnaDialog = false }) { Text("Chiudi") }
            }
        )
    }
    var showCircularTourDialog by remember { mutableStateOf(false) }
    var circularDistanceKm by remember { mutableFloatStateOf(100f) }
    var circularOrientation by remember { mutableIntStateOf(0) }
    var explorerEnabled by remember { mutableStateOf(true) }
    var explorerProfile by remember { mutableStateOf(ExplorerProfile.CURVES) }
    var useRoadIndex by remember(roadIndexBytes) { mutableStateOf(roadIndexBytes > 0) }
    var showSaveCircularDialog by remember { mutableStateOf(false) }
    var savedTourName by remember { mutableStateOf("") }
    var showSavedToursDialog by remember { mutableStateOf(false) }
    if (showSaveCircularDialog) {
        CenteredSettingsDialog(
            onDismissRequest = { showSaveCircularDialog = false },
            title = { Text("Salva tour per un altro giorno") },
            text = {
                OutlinedTextField(
                    value = savedTourName,
                    onValueChange = { savedTourName = it.take(80) },
                    singleLine = true,
                    label = { Text("Nome del tour") }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onSaveCircularTour(savedTourName.trim())
                    showSaveCircularDialog = false
                }, enabled = savedTourName.isNotBlank()) { Text("Salva") }
            },
            dismissButton = {
                TextButton(onClick = { showSaveCircularDialog = false }) {
                    Text("Annulla")
                }
            }
        )
    }
    if (showSavedToursDialog) {
        CenteredSettingsDialog(
            onDismissRequest = { showSavedToursDialog = false },
            title = { Text("I miei tour salvati") },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 480.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (savedCircularTours.isEmpty()) {
                        Text("Nessun tour salvato.")
                    }
                    savedCircularTours.forEach { tour ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            color = MotoChatColors.SurfaceRaised,
                            border = BorderStroke(1.dp, MotoChatColors.Outline)
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text("TOUR CIRCOLARE · VALHALLA",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MotoChatColors.Green)
                                Text(tour.title, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "${tour.desiredKm} km richiesti · " +
                                        "${tour.mandatory.size} luoghi obbligatori · " +
                                        "${tour.via.size} tappe",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MotoChatColors.TextMuted
                                )
                                Button(
                                    onClick = {
                                        showSavedToursDialog = false
                                        onOpenSavedCircularTour(tour, false)
                                    },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                                    shape = RoundedCornerShape(28.dp)
                                ) {
                                    Icon(Icons.Default.Place, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text("CARICA SU MAPPA",
                                        style = MaterialTheme.typography.labelMedium)
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            showSavedToursDialog = false
                                            onOpenSavedCircularTour(tour, true)
                                        },
                                        enabled = currentLocation != null,
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                        shape = RoundedCornerShape(24.dp),
                                        border = BorderStroke(1.dp, MotoChatColors.Outline)
                                    ) {
                                        Text("Parti da qui", maxLines = 1)
                                    }
                                    IconButton(
                                        onClick = { onDeleteSavedCircularTour(tour.id) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Delete,
                                            contentDescription = "Elimina ${tour.title}",
                                            tint = MotoChatColors.Error
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Text("La rotta viene ricalcolata da Valhalla all'apertura. " +
                        "Partenza salvata mostra il progetto originale; " +
                        "Da qui chiude il giro alla posizione GPS attuale.",
                        style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = { showSavedToursDialog = false }) {
                    Text("Chiudi")
                }
            }
        )
    }
    var circularPoiQuery by remember { mutableStateOf("") }
    if (showCircularTourDialog) {
        CenteredSettingsDialog(
            onDismissRequest = { showCircularTourDialog = false },
            title = { Text(if (explorerEnabled) "Road DNA Explorer" else "Tour circolare con tappe") },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 520.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        color = MotoChatColors.SurfaceRaised,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, MotoChatColors.Outline)
                    ) {
                        Text(
                            "Partenza e arrivo dalla posizione GPS. " +
                                "Le tappe scelte da te hanno sempre priorità.",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.fillMaxWidth().padding(14.dp)
                        )
                    }
                    Surface(
                        color = MotoChatColors.SurfaceRaised,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, MotoChatColors.Outline)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("DISTANZA INDICATIVA",
                                style = MaterialTheme.typography.labelSmall,
                                color = MotoChatColors.TextMuted)
                            Text("${circularDistanceKm.toInt()} km",
                                style = MaterialTheme.typography.titleMedium,
                                color = MotoChatColors.Green)
                        }
                    }
                    Slider(
                        value = circularDistanceKm,
                        onValueChange = { circularDistanceKm = it.roundToInt().toFloat() },
                        valueRange = 30f..300f, steps = 26
                    )
                    Text("DIREZIONE PREVALENTE",
                        style = MaterialTheme.typography.labelSmall,
                        color = MotoChatColors.TextMuted)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(0 to "N", 90 to "E", 180 to "S", 270 to "O")
                            .forEach { (degrees, label) ->
                                FilterChip(
                                    selected = circularOrientation == degrees,
                                    onClick = { circularOrientation = degrees },
                                    modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    label = { Text(label, style = MaterialTheme.typography.labelLarge) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = MotoChatColors.SurfaceRaised,
                                        labelColor = MotoChatColors.Text,
                                        selectedContainerColor = MotoChatColors.Green,
                                        selectedLabelColor = MotoChatColors.OnGreen
                                    )
                                )
                            }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = explorerEnabled, onCheckedChange = { explorerEnabled = it })
                        Text("Explorer · fino a 3 itinerari offline")
                    }
                    if (explorerEnabled) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ExplorerProfile.entries.forEach { profile ->
                                FilterChip(selected = explorerProfile == profile,
                                    onClick = { explorerProfile = profile },
                                    label = { Text(profile.label) })
                            }
                        }
                        if (roadIndexBytes > 0 && circularMandatoryStops.isEmpty()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = useRoadIndex, onCheckedChange = { useRoadIndex = it })
                                Text("DNA stradale · giri mirati")
                            }
                        }
                        Text("Curve, distanza, dislivello e luoghi vicini: valori indicativi. " +
                            "Richiede Valhalla offline; con più tappe obbligatorie può risultare un solo giro.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Text("Luoghi da visitare (${circularMandatoryStops.size}/8)",
                        style = MaterialTheme.typography.titleSmall)
                    circularMandatoryStops.forEachIndexed { index, stop ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MotoChatColors.SurfaceRaised,
                            border = BorderStroke(1.dp, MotoChatColors.Outline)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(start = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("${index + 1}", color = MotoChatColors.Green,
                                    style = MaterialTheme.typography.labelLarge)
                                Text(stop.name,
                                    modifier = Modifier.weight(1f).padding(start = 8.dp),
                                    maxLines = 2,
                                    style = MaterialTheme.typography.bodyMedium)
                                IconButton(
                                    onClick = { onMoveCircularMandatoryStop(index, -1) },
                                    enabled = index > 0
                                ) {
                                    Icon(Icons.Default.KeyboardArrowUp,
                                        contentDescription = "Sposta tappa su")
                                }
                                IconButton(
                                    onClick = { onMoveCircularMandatoryStop(index, 1) },
                                    enabled = index < circularMandatoryStops.lastIndex
                                ) {
                                    Icon(Icons.Default.KeyboardArrowDown,
                                        contentDescription = "Sposta tappa giù")
                                }
                                IconButton(onClick = { onRemoveCircularMandatoryStop(index) }) {
                                    Icon(Icons.Default.Delete,
                                        contentDescription = "Rimuovi tappa obbligatoria",
                                        tint = MotoChatColors.Error)
                                }
                            }
                        }
                    }
                    if (circularMandatoryStops.size < 8) {
                        OutlinedTextField(
                            value = circularPoiQuery,
                            onValueChange = { circularPoiQuery = it },
                            label = { Text("Cerca passo, lago, paese o coordinate") },
                            shape = RoundedCornerShape(16.dp),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            trailingIcon = {
                                IconButton(
                                    onClick = { onSearchWaypoint(circularPoiQuery) },
                                    enabled = circularPoiQuery.isNotBlank()
                                ) {
                                    Icon(Icons.Default.Search, contentDescription = "Cerca luogo")
                                }
                            },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = { onSearchWaypoint(circularPoiQuery) })
                        )
                        if (waypointSearching) LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth())
                        if (waypointSearchError != null) Text(
                            waypointSearchError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                        waypointSearchResults.take(5).forEach { place ->
                            ListItem(
                                headlineContent = { Text(place.name) },
                                supportingContent = {
                                    Text(listOf(place.displayArea.ifBlank { place.address },
                                        place.distanceLabel).filter { it.isNotBlank() }
                                        .joinToString(" · "), maxLines = 1)
                                },
                                leadingContent = {
                                    Icon(Icons.Default.Add, contentDescription = null)
                                },
                                modifier = Modifier.clickable {
                                    onAddCircularMandatoryStop(place)
                                    circularPoiQuery = ""
                                }
                            )
                        }
                    }
                    Text(
                        "Seleziona i luoghi nell'ordine di visita. " +
                            "Con una sola tappa si aggiunge un punto automatico; " +
                            "con più tappe non vengono aggiunte deviazioni artificiali. " +
                            "La lunghezza reale dipenderà da Valhalla.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    showCircularTourDialog = false
                    if (explorerEnabled) onRoadDnaExplorer(circularDistanceKm.roundToInt(), circularOrientation, explorerProfile, useRoadIndex && roadIndexBytes > 0)
                    else onCircularTour(circularDistanceKm.roundToInt(), circularOrientation)
                }, enabled = !isNavigating && !isLoading,
                    modifier = Modifier.heightIn(min = 52.dp)) {
                    Text(if (explorerEnabled) "Genera itinerari" else "Calcola tour circolare",
                        style = MaterialTheme.typography.labelMedium)
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { showCircularTourDialog = false },
                    modifier = Modifier.heightIn(min = 52.dp)) {
                    Text("Annulla")
                }
            }
        )
    }
    var searchQuery by remember { mutableStateOf("") }
    var showOfflineDialog by remember { mutableStateOf(false) }
    var corridorConfirmation by remember(routePreview,routeOptions,selectedRouteIndex) { mutableStateOf<Int?>(null) }
    var corridorDestination by remember(routePreview,routeOptions,selectedRouteIndex) { mutableStateOf<PlaceSearchResult?>(null) }
    var corridorCheckRequest by remember(routePreview,routeOptions,selectedRouteIndex) { mutableStateOf<PlaceSearchResult?>(null) }
    LaunchedEffect(routePreview,routeOptions,selectedRouteIndex,isNavigating,corridorCheckRequest) {
        val destination=corridorCheckRequest ?: return@LaunchedEffect
        if(isNavigating) { corridorCheckRequest=null;return@LaunchedEffect }
        val count=onCorridorTileCount()
        corridorCheckRequest=null
        if(count==0) onStartNavigation(destination)
        else { corridorDestination=destination; corridorConfirmation=count }
    }
    if (corridorConfirmation != null && corridorDestination != null) {
        val count = corridorConfirmation!!
        CenteredSettingsDialog(
            onDismissRequest = { corridorConfirmation = null; corridorDestination = null },
            title = { Text(if(count == -2 || count == -3) "Copertura stradale MotoMap Next" else "Prepara strade OpenFreeMap") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(
                if (count == -2) "MotoMap Next: almeno un campione del percorso senza strada vicina. " +
                    "Il download OpenFreeMap prepara la cache per il lettore V4; non modifica il lettore Next."
                else if (count == -3) "Copertura MotoMap Next non verificata (lettore occupato, percorso lungo o dati non disponibili). " +
                    "Puoi avviare senza download oppure preparare manualmente la cache per V4."
                else if (count < 0) "Corridoio troppo grande o geometria non disponibile. " +
                    "Puoi navigare senza scaricare: importa un pacchetto MotoMap ZIP per le strade."
                else "Scaricare ${count} tile mancanti del corridoio per uso offline? " +
                    "Limite: 3000 tile / 50 MB, una richiesta alla volta. " +
                    "Valhalla parte subito; le strade grigie saranno visibili al termine del download. " +
                    "Dati © OpenStreetMap contributors / OpenMapTiles / OpenFreeMap."
            ) } },
            confirmButton = {
                TextButton(onClick = {
                    val destination = corridorDestination!!
                    corridorConfirmation = null
                    corridorDestination = null
                    onStartNavigation(destination)
                    if (count > 0 || count == -2 || count == -3) onDownloadCorridor()
                }) { Text(if (count == -2 || count == -3) "Avvia e scarica per V4" else if (count > 0) "Avvia e scarica" else "Avvia navigazione") }
            },
            dismissButton = {
                TextButton(onClick = {
                    val destination = corridorDestination!!
                    corridorConfirmation = null
                    corridorDestination = null
                    onStartNavigation(destination)
                }) { Text("Avvia senza download") }
            }
        )
    }

    var showMoreMenu by remember { mutableStateOf(false) }
    var showRoadDnaKeysDialog by remember { mutableStateOf(false) }
    if (showRoadDnaKeysDialog) {
        var geoDraft by remember(showRoadDnaKeysDialog) { mutableStateOf("") }
        var tripDraft by remember(showRoadDnaKeysDialog) { mutableStateOf("") }
        CenteredSettingsDialog(
            onDismissRequest = { showRoadDnaKeysDialog = false },
            title = { Text("API Road DNA") },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 490.dp)
                    .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Chiavi personali, conservate cifrate sul dispositivo " +
                        "ed escluse dal backup. Non vengono incluse nei log.")
                    HorizontalDivider()
                    @Composable
                    fun ProviderCard(
                        name: String,
                        provider: String,
                        configured: Boolean,
                        value: String,
                        onValueChange: (String) -> Unit,
                        onSave: () -> Unit
                    ) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = MotoChatColors.SurfaceRaised,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, MotoChatColors.Outline)
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(name, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        if (configured) "CONFIGURATA" else "NON CONFIGURATA",
                                        color = if (configured) MotoChatColors.Green
                                            else MotoChatColors.Warning,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                                OutlinedTextField(
                                    value = value,
                                    onValueChange = onValueChange,
                                    label = { Text("Chiave ${name}") },
                                    shape = RoundedCornerShape(12.dp),
                                    visualTransformation = PasswordVisualTransformation(),
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    TextButton(
                                        onClick = onSave,
                                        enabled = value.isNotBlank() && !roadDnaKeyBusy,
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) { Text("Salva") }
                                    TextButton(
                                        onClick = { onTestRoadDnaKey(provider) },
                                        enabled = configured && !roadDnaKeyBusy,
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) { Text("Verifica") }
                                    TextButton(
                                        onClick = { onDeleteRoadDnaKey(provider) },
                                        enabled = configured && !roadDnaKeyBusy,
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) {
                                        Text("Elimina", color = MotoChatColors.Error)
                                    }
                                }
                            }
                        }
                    }
                    ProviderCard(
                        name = "Geoapify",
                        provider = "geoapify",
                        configured = geoapifyConfigured,
                        value = geoDraft,
                        onValueChange = { geoDraft = it },
                        onSave = {
                            onSaveRoadDnaKey("geoapify", geoDraft)
                            geoDraft = ""
                        }
                    )
                    ProviderCard(
                        name = "OpenTripMap",
                        provider = "opentripmap",
                        configured = opentripmapConfigured,
                        value = tripDraft,
                        onValueChange = { tripDraft = it },
                        onSave = {
                            onSaveRoadDnaKey("opentripmap", tripDraft)
                            tripDraft = ""
                        }
                    )
                    if (roadDnaKeyBusy) CircularProgressIndicator()
                    if (roadDnaKeyStatus != null) Text(roadDnaKeyStatus)
                    Text("OpenTripMap richiede la chiave come parametro HTTPS; " +
                        "non viene mai stampata nell'app. Limita la quota delle chiavi " +
                        "nei rispettivi pannelli provider.",
                        style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = { showRoadDnaKeysDialog = false }) {
                    Text("Chiudi")
                }
            }
        )
    }
    var showCoffeeDialog by remember { mutableStateOf(false) }
    var showDiagnosticsDialog by remember { mutableStateOf(false) }
    var showInfoDialog by remember { mutableStateOf(false) }
    var showRoutePreferencesDialog by remember { mutableStateOf(false) }
    var showWaypointsSheet by remember { mutableStateOf(false) }
    val c7StopPending = !com.motogps.android.ai.C7Runtime.satisfied(c7RequiredStop,routeWaypoints)
    LaunchedEffect(c7StopPending,routePreview,routeOptions.isNotEmpty()) {
        if (c7StopPending && routePreview != null && routeOptions.isNotEmpty() && !isNavigating)
            showWaypointsSheet = true
    }
    var showAiTestDialog by remember { mutableStateOf(false) }
    var showAiVoiceSheet by remember { mutableStateOf(false) }
    var voiceSheetNeedsPermission by remember { mutableStateOf(false) }
    // Pin the editor state at voice entry. A result cannot affect a different
    // draft or a subsequently selected itinerary.
    var contextVoiceAnchor by remember {
        mutableStateOf<Triple<com.motogps.android.viewmodel.ActiveItineraryDraft?, PlaceSearchResult, List<PlaceSearchResult>>?>(null)
    }
    val editorAnchor: Triple<com.motogps.android.viewmodel.ActiveItineraryDraft?, PlaceSearchResult, List<PlaceSearchResult>>? =
        if (isNavigating && !hasArrived && activeItineraryDraft != null)
            Triple(activeItineraryDraft, activeItineraryDraft.destination, activeItineraryDraft.pending)
        else if (!isNavigating && routePreview != null && showWaypointsSheet)
            Triple(null, routePreview, routeWaypoints.toList())
        else null
    var voiceCommandSerial by remember { mutableLongStateOf(0L) }
    var editorVoiceCommand by remember { mutableStateOf<Pair<Long, ContextualRouteCommand>?>(null) }
    var editorVoiceCommandAnchor by remember {
        mutableStateOf<Triple<com.motogps.android.viewmodel.ActiveItineraryDraft?, PlaceSearchResult, List<PlaceSearchResult>>?>(null)
    }
    LaunchedEffect(editorAnchor) {
        if (editorVoiceCommandAnchor != editorAnchor) {
            editorVoiceCommand = null
            editorVoiceCommandAnchor = null
        }
    }

    var centerOnLocationTrigger by remember { mutableStateOf(0) }
    var activeMapView by remember { mutableStateOf<MapView?>(null) }
    var longPressDestination by remember { mutableStateOf<Pair<Double, Double>?>(null) }

    val focusManager = LocalFocusManager.current
    val context = LocalContext.current
    val mapPreferences = remember(context) { context.getSharedPreferences("moto_chat_map_style", android.content.Context.MODE_PRIVATE) }
    var nightMapEnabled by remember { mutableStateOf(mapPreferences.getBoolean("night_map", true)) }

    val aiMicPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            voiceSheetNeedsPermission = false
            showAiVoiceSheet = true
            onAiStartVoiceSheet(contextVoiceAnchor != null)
        } else {
            voiceSheetNeedsPermission = true
            showAiVoiceSheet = true
            onAiAudioPermissionDenied()
        }
    }

    fun openContextVoice() {
        val anchor = editorAnchor ?: return
        if (isLoading || activeItineraryBusy) return
        contextVoiceAnchor = anchor
        editorVoiceCommand = null
        onSmartStopCancel()
        focusManager.clearFocus()
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            voiceSheetNeedsPermission = false
            showAiVoiceSheet = true
            onAiStartVoiceSheet(true)
        } else aiMicPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    LaunchedEffect(isNavigating, editorAnchor, showAiVoiceSheet) {
        if (showAiVoiceSheet && ((contextVoiceAnchor == null && isNavigating) ||
                (contextVoiceAnchor != null && contextVoiceAnchor != editorAnchor))) {
            showAiVoiceSheet = false
            contextVoiceAnchor = null
            editorVoiceCommand = null
            onAiDismissVoiceSheet()
        }
    }

    LaunchedEffect(showOfflineDialog) {
        if (showOfflineDialog) {
            onRefreshMaps()
        }
    }

    if (routePreview != null && !isNavigating && showWaypointsSheet && !showAiVoiceSheet) {
        val option = routeOptions.getOrNull(selectedRouteIndex)
        val planningPoints = remember(option, routePreview) {
            if (option != null) extractGeoPoints(option, null, routePreview) else emptyList()
        }
        RouteWaypointsSheet(
            waypoints = routeWaypoints,
            searchResults = waypointSearchResults,
            searching = waypointSearching,
            error = waypointSearchError,
            onSearch = onSearchWaypoint,
            onAdd = onAddWaypoint,
            onRemove = onRemoveWaypoint,
            onMove = onMoveWaypoint,
            onDismiss = { onSmartStopCancel(); showWaypointsSheet = false },
            activeBusy = isLoading,
            planningPoints = planningPoints,
            planningDestination = routePreview,
            lockedStop = c7RequiredStop.takeIf { c7StopPending },
            currentLocation = currentLocation,
            nightMode = nightMapEnabled,
            smartStops = smartStops,
            onSmartStopSearch = onSmartStopSearch,
            onSmartStopSelect = onSmartStopSelect,
            onSmartStopCancel = onSmartStopCancel,
            onOpenContextVoice = { openContextVoice() },
            voiceCommand = editorVoiceCommand.takeIf { editorVoiceCommandAnchor == editorAnchor },
            onVoiceCommandConsumed = { editorVoiceCommand = null; editorVoiceCommandAnchor = null }
        )
    }

    if (isNavigating && !hasArrived && activeItineraryDraft != null && !showAiVoiceSheet) {
        RouteWaypointsSheet(
            waypoints = activeItineraryDraft.pending,
            searchResults = waypointSearchResults,
            searching = waypointSearching,
            error = waypointSearchError,
            onSearch = onSearchWaypoint,
            onAdd = onAddActiveWaypoint,
            onRemove = onRemoveActiveWaypoint,
            onMove = onMoveActiveWaypoint,
            onDismiss = onCloseActiveItinerary,
            activeDraft = activeItineraryDraft,
            activeBusy = activeItineraryBusy,
            activeError = activeItineraryError,
            onApply = onApplyActiveItinerary,
            onReplaceDestination = onReplaceActiveDestination,
            routePoints = activeRouteOverview?.points.orEmpty(),
            currentLocation = currentLocation,
            nightMode = nightMapEnabled,
            smartStops = smartStops,
            onSmartStopSearch = onSmartStopSearch,
            onSmartStopSelect = onSmartStopSelect,
            onSmartStopCancel = onSmartStopCancel,
            onOpenContextVoice = { openContextVoice() },
            voiceCommand = editorVoiceCommand.takeIf { editorVoiceCommandAnchor == editorAnchor },
            onVoiceCommandConsumed = { editorVoiceCommand = null; editorVoiceCommandAnchor = null }
        )
    }

    val wideRouteOptions = androidx.compose.ui.platform.LocalConfiguration.current.let {
        it.screenWidthDp > it.screenHeightDp && it.screenWidthDp >= 480
    }
    if (!isNavigating && showRoutePreferencesDialog && (routePreview == null || !wideRouteOptions)) {
        RoutePreferencesDialog(
            preferences = if (routePreview == null) defaultRoutePreferences else routePreferences,
            onChange = onRoutePreferencesChange,
            onDismiss = { showRoutePreferencesDialog = false }
        )
    }

    if (showCoffeeDialog) {
        var draftMinutes by remember(showCoffeeDialog) {
            mutableFloatStateOf(coffeeTimeoutMinutes.toFloat())
        }
        CenteredSettingsDialog(
            onDismissRequest = { showCoffeeDialog = false },
            title = { Text("☕ Pausa caffè") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Dopo 30 secondi senza Bluetooth lo schermo si spegne, " +
                            "ma il dispositivo resta raggiungibile. Se torni " +
                            "prima del limite, si riaccende e riprende la navigazione."
                    )
                    Text("Spegnimento dopo: ${draftMinutes.roundToInt()} minuti",
                        style = MaterialTheme.typography.titleMedium)
                    Slider(
                        value = draftMinutes,
                        onValueChange = { draftMinutes = it },
                        valueRange = 1f..30f,
                        steps = 28
                    )
                    Text("SCELTA RAPIDA CON GUANTI", style = MaterialTheme.typography.labelSmall,
                        color = MotoChatColors.Green)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        listOf(5, 10, 15, 30).forEach { minutes ->
                            FilterChip(
                                selected = draftMinutes.roundToInt() == minutes,
                                onClick = { draftMinutes = minutes.toFloat() },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                label = { Text("${minutes}m", maxLines = 1) }
                            )
                        }
                    }
                    Text(
                        "Predefinito: 10 minuti · Massimo: 30 minuti. " +
                            "Dopo lo spegnimento serve il pulsante fisico. " +
                            "L'arrivo mantiene lo spegnimento dopo 2 minuti.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onCoffeeTimeoutChange(draftMinutes.roundToInt().coerceIn(1, 30))
                    showCoffeeDialog = false
                }) { Text("Salva") }
            },
            dismissButton = {
                TextButton(onClick = { showCoffeeDialog = false }) {
                    Text("Annulla")
                }
            }
        )
    }

    if (showInfoDialog) {
        MotoChatInfoDialog(onDismiss = { showInfoDialog = false })
    }

    if (showDiagnosticsDialog) {
        var selectedDiagnosticLevel by remember { mutableIntStateOf(1) }
        var showDisplayProfile by remember { mutableStateOf(false) }
        var autoBenchmark by remember { mutableStateOf(false) }
        var teOffDisplay by remember { mutableStateOf(true) }
        var stationaryBench by remember { mutableStateOf(false) }
        var confirmDisplayRestart by remember { mutableStateOf(false) }
        CenteredSettingsDialog(
            onDismissRequest = { showDiagnosticsDialog = false },
            title = { Text("Diagnostica completa") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        "La registrazione GPS Android funziona anche senza ESP32. " +
                            "Gli eventi del display si aggiungono quando il Bluetooth è operativo. " +
                            "I log Android sono già disponibili senza avviare una registrazione.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MotoChatColors.SurfaceRaised,
                        border = BorderStroke(1.dp, MotoChatColors.Outline)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("STATO REGISTRAZIONE",
                                style = MaterialTheme.typography.labelSmall,
                                color = MotoChatColors.TextMuted)
                            Text(
                                when {
                                    replayRecording && diagnosticMode != 0 ->
                                        "Registrazione attiva: GPS + ESP32 (" +
                                            (if (diagnosticMode == 2) "DEBUG" else "BASE") + ")"
                                    replayRecording ->
                                        "Android attivo · ESP32 assente o log non disponibile"
                                    else -> "Registrazione disattivata"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (replayRecording) MotoChatColors.Green
                                    else MotoChatColors.Warning
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = { showDisplayProfile = !showDisplayProfile },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Test rendering ESP32") }
                    var showAndroidRenderPreview by remember { mutableStateOf(false) }
                    OutlinedButton(
                        onClick = { showAndroidRenderPreview = !showAndroidRenderPreview },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Test rendering Android (sperimentale)") }
                    if (showAndroidRenderPreview) RenderOffloadPreview()
                    Text("Renderer ESP32 sperimentale", style = MaterialTheme.typography.labelLarge)
                    FilterChip(selected = renderModeRequested == 0,
                        onClick = { onRenderModeRequested(0) },
                        label = { Text("Legacy") })
                    FilterChip(selected = renderModeRequested == 1,
                        onClick = { onRenderModeRequested(1) },
                        label = { Text("Shadow BLE · solo misure") })
                    FilterChip(selected = renderModeRequested == 2,
                        onClick = { onRenderModeRequested(2) },
                        label = { Text("Offload 2D · prova di parità") })
                    Text(when(renderModeRequested) {
                        1 -> "Riconnetti con firmware Shadow. Il display resta legacy."
                        2 -> "Riconnetti con firmware Shadow. Offload 2D soltanto se coincide con il frame legacy; altrimenti fallback."
                        else -> "Legacy. Eventuale stream sperimentale interrotto; riconnetti per confermare il cambio."
                    }, style = MaterialTheme.typography.bodySmall)

                    if (showDisplayProfile) {
                        Text(displayProfileStatus, style = MaterialTheme.typography.bodyMedium)
                        if (displayProfileMetrics.isNotBlank()) {
                            Text(displayProfileMetrics, style = MaterialTheme.typography.bodyMedium)
                        }
                        Text("QSPI 30 MHz · Dual Core · Dirty 4×4", style = MaterialTheme.typography.bodyMedium)
                        Text("Sincronizzazione display", style = MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(selected = teOffDisplay, onClick = { teOffDisplay = true },
                                enabled = displayIsolationSupported, label = { Text("TE OFF") })
                            FilterChip(selected = !teOffDisplay, onClick = { teOffDisplay = false },
                                label = { Text("TE ON") })
                        }
                        if (!dualCoreSupported || !displayIsolationSupported) {
                            Text("Serve un firmware compatibile con Dual Core e controllo TE.",
                                style = MaterialTheme.typography.bodySmall)
                        }
                        Text("Rotazione mappa da fermo", style = MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(selected = !stationaryBench && !autoBenchmark, onClick = { stationaryBench = false; autoBenchmark = false },
                                label = { Text("Normale") })
                            FilterChip(selected = stationaryBench, onClick = { stationaryBench = true; autoBenchmark = false },
                                enabled = stationaryBenchSupported, label = { Text("Test da fermo") })
                        }
                        FilterChip(selected = autoBenchmark,
                            onClick = { autoBenchmark = true; stationaryBench = false },
                            enabled = autoBenchmarkSupported, label = { Text("Benchmark automatico") })
                        if (autoBenchmark) Text("Solo banco: scena sintetica fissa, 6 fasi / 110 s, BLE non connesso durante il test. Leggi il monitor seriale. Riavvio automatico a fine test; non guidare.",
                            style = MaterialTheme.typography.bodySmall)
                        if (stationaryBench) Text("Solo al banco, non guidare: sblocca il giroscopio da fermo e usa la cadenza motion elevata. Spegni e riaccendi prima di guidare.",
                            style = MaterialTheme.typography.bodySmall)
                        Text("Solo a moto ferma. TE OFF è stato approvato su strada; TE ON resta disponibile per confronto. " +
                            "Ogni applicazione riavvia l'ESP32; il successivo reset ripristina il riferimento del firmware. " +
                            "Se il display si blocca, spegni e riaccendi. Avvia la diagnostica BASE per registrare i dati.",
                            style = MaterialTheme.typography.bodySmall)
                        Button(onClick = { confirmDisplayRestart = true },
                            enabled = displayProfileSupported && dualCoreSupported && displayIsolationSupported &&
                                (!stationaryBench || stationaryBenchSupported) &&
                                (!autoBenchmark || autoBenchmarkSupported),
                            modifier = Modifier.fillMaxWidth()) { Text("Applica e riavvia ESP32") }
                        TextButton(onClick = onDisplayProfileQuery, enabled = displayProfileSupported) {
                            Text("Leggi profilo attivo")
                        }
                    }
                    if (!replayRecording) {
                        Text("Dettaglio eventi ESP32 (se disponibile)", style = MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for ((mode, label) in listOf(1 to "BASE", 2 to "DEBUG")) {
                                OutlinedButton(
                                    onClick = { selectedDiagnosticLevel = mode },
                                    modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                                    shape = RoundedCornerShape(16.dp),
                                    border = BorderStroke(
                                        if (selectedDiagnosticLevel == mode) 1.5.dp else 1.dp,
                                        if (selectedDiagnosticLevel == mode) MotoChatColors.Green
                                            else MotoChatColors.Outline
                                    ),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = if (selectedDiagnosticLevel == mode)
                                            MotoChatColors.GreenSoft
                                        else MotoChatColors.SurfaceRaised
                                    )
                                ) {
                                    Text((if (selectedDiagnosticLevel == mode) "✓ " else "") + label)
                                }
                            }
                        }
                        Text(
                            "Una nuova sessione sostituisce il precedente replay GPS non esportato.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Button(
                        onClick = {
                            onUnifiedDiagnosticModeChange(
                                if (replayRecording) 0 else selectedDiagnosticLevel
                            )
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                    ) {
                        Text(if (replayRecording) "Ferma diagnostica completa"
                            else "Avvia diagnostica completa")
                    }
                    OutlinedButton(
                        onClick = {
                            showDiagnosticsDialog = false
                            onExportAndroidLogs()
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                    ) { Text("Esporta solo log Android (ZIP)") }
                    Text("Per ricerca, BERTino e problemi dell'app: nessun replay GPS o log ESP32.",
                        style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(
                        onClick = {
                            showDiagnosticsDialog = false
                            onExportDiagnostics()
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                        enabled = replayRecording || diagnosticMode == 0
                    ) {
                        Text("Ferma ed esporta tutto (ZIP)")
                    }
                    Text(
                        "Lo ZIP contiene log Android, eventi ESP32 e tutte le parti GPS " +
                            "JSONL, utilizzabili nel simulatore. Include coordinate e percorsi: " +
                            "condividilo solo volontariamente.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showDiagnosticsDialog = false }) {
                    Text("Chiudi")
                }
            }
        )
        if (confirmDisplayRestart) {
            AlertDialog(
                onDismissRequest = { confirmDisplayRestart = false },
                title = { Text("Riavvia ESP32?") },
                text = { Text("Solo a moto ferma: 30 MHz, Dual Core, dirty 4×4, " +
                    (if (teOffDisplay) "TE OFF" else "TE ON / fine VBlank") +
                    (if (autoBenchmark) ", BENCHMARK AUTOMATICO (non guidare; BLE offline fino al termine)" else if (stationaryBench) ", TEST DA FERMO (non guidare)" else "") +
                    ". La navigazione Android resta attiva; il display si disconnette temporaneamente.") },
                confirmButton = {
                    TextButton(onClick = {
                        confirmDisplayRestart = false
                        onDisplayProfileApply(teOffDisplay, stationaryBench, autoBenchmark)
                    }, enabled = displayProfileSupported && dualCoreSupported && displayIsolationSupported &&
                                (!stationaryBench || stationaryBenchSupported) &&
                                (!autoBenchmark || autoBenchmarkSupported)) { Text("Riavvia") }
                },
                dismissButton = {
                    TextButton(onClick = { confirmDisplayRestart = false }) { Text("Annulla") }
                }
            )
        }
    }

    if (showOfflineDialog) {
        OfflineMapsDialog(
            savedMaps = savedMaps,
            photonInstalledBytes = photonInstalledBytes,
            roadDnaInstalledBytes = roadDnaInstalledBytes,
            speedPackBytes = speedPackBytes,
            speedPackDiagnostic = speedPackDiagnostic,
            speedPackDeviceEnabled = speedPackDeviceEnabled,
            onSpeedPackDeviceEnabledChange = onSpeedPackDeviceEnabledChange,
            speedPackDiagnosticStatus = speedPackDiagnosticStatus,
            onSpeedPackDiagnosticChange = onSpeedPackDiagnosticChange,
            onImportSpeedPack = onImportSpeedPack,
            roadIndexBytes = roadIndexBytes,
            onImportRoadIndex = onImportRoadIndex,
            elevationInstalledBytes = elevationInstalledBytes,
            onImportElevation = onImportElevation,
            onImportTourist = onImportTourist,
            photonImporting = photonImporting,
            photonStatus = photonStatus,
            onImportPhoton = onImportPhoton,
            onDeletePhoton = onDeletePhoton,
            valhallaInstalledBytes = valhallaInstalledBytes,
            valhallaImporting = valhallaImporting,
            valhallaStatus = valhallaStatus,
            isNavigating = isNavigating,
            onImportValhalla = onImportValhalla,
            onCancelValhalla = onCancelValhalla,
            onDeleteValhalla = onDeleteValhalla,
            onDeleteMap = onDeleteMap,
            onDeleteOpenFreeMap = onDeleteOpenFreeMap,
            managementBlockedReason = when {
                isNavigating || freeNavigation -> "Arresta la navigazione prima di gestire le mappe."
                isLoading -> "Attendi il completamento del calcolo."
                isDownloadingMap || photonImporting || valhallaImporting -> "Attendi la fine del download o dell’importazione."
                else -> null
            },
            onImportOsmPack = onImportOsmPack,
            onImportUnifiedPack = onImportUnifiedPack,
            downloadStatus = downloadStatus,
            downloadProgress = downloadProgress,
            isDownloadingMap = isDownloadingMap,
            onCancelDownload = onCancelDownload,
            onDismiss = { showOfflineDialog = false }
        )
    }

    val c7EffectivePreferences = aiTestUiState.c7RouteContext?.let {
        com.motogps.android.ai.C7ProfilePolicy.forRoute(defaultRoutePreferences,it.intent,it.explicitPreferences)
    }
    val runTouristSearch: (com.motogps.android.viewmodel.TouristZone, Boolean) -> Unit = { zone, trip ->
        val center = zone.center?.let { it.latitude to it.longitude }
        if (showAiTestDialog) onAiResetSession() else onAiDismissVoiceSheet()
        showAiTestDialog = false
        showAiVoiceSheet = false
        contextVoiceAnchor = null
        showRoadDnaDialog = false
        showRoadDnaResults = false
        zoneMapMode = true
        nearbySearchMode = center == null
        zonePickedCenter = center
        zoneCategoryId = zone.category
        zoneSearchStarted = true
        onlineSuggestionsForMap = emptyList()
        selectedOnlineSuggestion = null
        selectedNearbyOffline = null
        selectedOnlineRoadDnaAccess = null
        zoneMapRef = null
        showOnlineSuggestionsMap = false
        showRoadDnaCenterPicker = false
        showRoadDnaSearchParams = true
        onRoadDnaZoneClear()
        if (center == null) gpsMapRecenterId++
        onTouristZoneSearch(center, zoneRadiusKm, zone.category, trip)
    }
    if (showAiTestDialog) {
        MotoAiTestScreen(
            touristGeo = geoapifyConfigured,
            touristTrip = opentripmapConfigured,
            onTouristSearch = runTouristSearch,
            state = aiTestUiState,
            isNavigating = isNavigating,
            onInitialize = onAiInitialize,
            onResetSession = onAiResetSession,
            onPromptChange = onAiPromptChange,
            onSendPrompt = onAiSendPrompt,
            onCancelInference = onAiCancelInference,
            onToggleVoiceRecording = onAiToggleVoice,
            onCancelVoiceRecording = onAiCancelVoice,
            onAudioPermissionDenied = onAiAudioPermissionDenied,
            onSelectPoiCandidate = onAiSelectPoiCandidate,
            onSelectRouteComparison = onAiSelectRouteComparison,
            onCheckWeather = onAiCheckWeather,
            c7EffectivePreferences = c7EffectivePreferences,
            canSaveC7Profile = routePreview == null && !isNavigating && !isLoading,
            onSaveC7Profile = { change ->
                if (routePreview == null && !isNavigating && !isLoading) {
                    onRoutePreferencesChange(change.applyTo(defaultRoutePreferences))
                    onAiResetSession()
                    showAiTestDialog = false
                }
            },
            onApplyRouteIntent = { intent, preselectedDna, selectedServicePoi, selectedComparisonOption ->
                showAiTestDialog = false
                val c7 = aiTestUiState.c7RouteContext?.takeIf { it.intent == intent }
                if (!aiTestUiState.c7Enabled || c7 != null)
                    onAiApplyRouteIntent(intent, preselectedDna, selectedServicePoi, selectedComparisonOption,c7)
            },
            onOpenOfflineMaps = {
                onAiCancelVoice()
                showAiTestDialog = false
                showOfflineDialog = true
            },
            onRefreshModel = onAiRefreshModel,
            onDismiss = {
                onAiCancelVoice()
                showAiTestDialog = false
            }
        )
    }

    if (showAiVoiceSheet && (!isNavigating || contextVoiceAnchor != null)) {
        MotoAiVoiceSheet(
            touristGeo = geoapifyConfigured,
            touristTrip = opentripmapConfigured,
            onTouristSearch = runTouristSearch,
            onVoiceChoice = onAiVoiceChoice,
            state = aiTestUiState,
            isNavigating = isNavigating,
            micPermissionMissing = voiceSheetNeedsPermission,
            onRequestMicPermission = {
                aiMicPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            },
            onRetryVoice = {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                if (granted) {
                    voiceSheetNeedsPermission = false
                    onAiStartVoiceSheet(contextVoiceAnchor != null)
                } else {
                    aiMicPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            },
            onRetryModelInit = {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                if (granted) {
                    voiceSheetNeedsPermission = false
                    onAiRetryVoiceModelInit(contextVoiceAnchor != null)
                } else {
                    aiMicPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            },
            onStopAndSendVoice = onAiStopVoiceRecording,
            onCancelVoiceOrInference = {
                onAiDismissVoiceSheet()
                showAiVoiceSheet = false
                contextVoiceAnchor = null
            },
            onSelectPoiCandidate = onAiSelectPoiCandidate,
            onSelectRouteComparison = onAiSelectRouteComparison,
            onCheckWeather = onAiCheckWeather,
            onOpenOfflineMaps = {
                onAiDismissVoiceSheet()
                showAiVoiceSheet = false
                contextVoiceAnchor = null
                showOfflineDialog = true
            },
            onStartRoute = { intent, preselectedDna, selectedServicePoi, selectedComparisonOption ->
                val normal = contextVoiceAnchor == null
                showAiVoiceSheet = false
                contextVoiceAnchor = null
                val c7 = aiTestUiState.c7RouteContext?.takeIf { it.intent == intent }
                val canApply = normal && (!aiTestUiState.c7Enabled || c7 != null)
                onAiDismissVoiceSheet()
                if (canApply)
                    onAiApplyRouteIntent(intent, preselectedDna, selectedServicePoi, selectedComparisonOption,c7)
            },
            onDismiss = {
                onAiDismissVoiceSheet()
                showAiVoiceSheet = false
                contextVoiceAnchor = null
            },
            c7EffectivePreferences = c7EffectivePreferences,
            canSaveC7Profile = routePreview == null && !isNavigating && !isLoading && contextVoiceAnchor == null,
            onSaveC7Profile = { change ->
                if (routePreview == null && !isNavigating && !isLoading && contextVoiceAnchor == null) {
                    onRoutePreferencesChange(change.applyTo(defaultRoutePreferences))
                    onAiDismissVoiceSheet()
                    showAiVoiceSheet = false
                }
            },
            contextualMode = contextVoiceAnchor != null,
            onContextualCommand = { command ->
                if (contextVoiceAnchor != null && contextVoiceAnchor == editorAnchor) {
                    editorVoiceCommandAnchor = editorAnchor
                    editorVoiceCommand = ++voiceCommandSerial to command
                }
                onAiDismissVoiceSheet()
                showAiVoiceSheet = false
                contextVoiceAnchor = null
            }
        )
    }

    if (freeNavigation && freeRenderFrame != null && !isNavigating) {
        androidx.activity.compose.BackHandler { onStopFreeNavigation() }
        FullNavigationOffload(
            feed = freeRenderFrame,
            night = nightMapEnabled,
            onToggleNight = {
                nightMapEnabled = !nightMapEnabled
                mapPreferences.edit().putBoolean("night_map", nightMapEnabled).apply()
            },
            hasArrived = false,
            onOverview = onStopFreeNavigation,
            onStop = onStopFreeNavigation,
            freeMode = true,
            onDownloadFreeArea = onDownloadFreeArea.takeUnless {
                com.motogps.android.map.next.Mn08Shadow.autonomous
            },
            freeDownloadBusy = isDownloadingMap,
            freeDownloadStatus = downloadStatus?.takeIf { it.startsWith("Zona libera:") },
            freeDownloadProgress = downloadProgress,
            onCancelFreeDownload = onCancelDownload
        )
        return
    }

    val displayConnected = NavigationReconnectPolicy.isReady(connectionState)
    var showFullNavigation by remember(isNavigating) { mutableStateOf(true) }
    if (isNavigating && localRenderFrame != null && showFullNavigation) {
        androidx.activity.compose.BackHandler { showFullNavigation = false }
        FullNavigationOffload(
            feed = localRenderFrame,
            night = nightMapEnabled,
            onToggleNight = {
                nightMapEnabled = !nightMapEnabled
                mapPreferences.edit().putBoolean("night_map", nightMapEnabled).apply()
            },
            hasArrived = hasArrived,
            onOverview = { showFullNavigation = false },
            onStop = onStopNavigation,
            nextWaypointToSkip = nextWaypointToSkip,
            isLoading = isLoading,
            onSkipNextWaypoint = onSkipNextWaypoint,
            onEditItinerary = onOpenActiveItinerary,
            itineraryBusy = activeItineraryBusy
        )
        return
    }

    androidx.activity.compose.BackHandler(enabled = wideRouteOptions && showRoutePreferencesDialog) {
        showRoutePreferencesDialog = false
    }
    Scaffold(
        containerColor = MotoChatColors.Background,
        contentColor = MotoChatColors.Text,
        topBar = {
            if (routePreview != null) {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MotoChatColors.Background,
                        titleContentColor = MotoChatColors.Text,
                        actionIconContentColor = MotoChatColors.TextMuted,
                        navigationIconContentColor = MotoChatColors.Text
                    ),
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Percorso", style = MaterialTheme.typography.titleLarge)
                            Surface(
                                color = MotoChatColors.GreenSoft,
                                shape = RoundedCornerShape(6.dp),
                                border = BorderStroke(1.dp, MotoChatColors.Green.copy(alpha = 0.35f))
                            ) {
                                Text(if (displayConnected) "ESP32 ON" else "ESP32 OFF", modifier = Modifier.padding(
                                    horizontal = 7.dp, vertical = 4.dp),
                                    color = if (displayConnected) MotoChatColors.Green else MotoChatColors.Warning,
                                    style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onBackToSearch) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Indietro")
                        }
                    },
                    actions = {
                        IconButton(onClick = {
                            nightMapEnabled = !nightMapEnabled
                            mapPreferences.edit().putBoolean("night_map", nightMapEnabled).apply()
                        }) {
                            Text(
                                text = if (nightMapEnabled) "☀" else "☾",
                                fontSize = 24.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.semantics {
                                    contentDescription = if (nightMapEnabled) "Mostra mappa chiara" else "Mostra mappa notturna"
                                }
                            )
                        }
                        Box {
                            IconButton(onClick = { showMoreMenu = true }) {
                                Icon(Icons.Default.MoreVert, contentDescription = "Altre opzioni")
                            }
                            DropdownMenu(expanded = showMoreMenu,
                                onDismissRequest = { showMoreMenu = false }) {
                                NavigationOverflowMenuItems(
                                    onDismissMenu = { showMoreMenu = false },
                                    onOpenCoffee = { showCoffeeDialog = true },
                                    onOpenOfflineMaps = { showOfflineDialog = true },
                                    onOpenAiTest = {
                                        onAiRefreshModel()
                                        showAiTestDialog = true
                                    },
                                    onOpenRoadDnaKeys = { showRoadDnaKeysDialog = true },
                                    onOpenDiagnostics = { showDiagnosticsDialog = true },
                                    onExportDiagnostics = onExportDiagnostics,
                                    onOpenInfo = { showInfoDialog = true },
                                    c7Enabled = aiTestUiState.c7Enabled,
                                    canSwitchNlu = false,
                                    onNluModeChange = onAiNluModeChange
                                )
                            }
                        }
                    }
                )
            } else {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MotoChatColors.Background,
                        titleContentColor = MotoChatColors.Text,
                        actionIconContentColor = MotoChatColors.TextMuted,
                        navigationIconContentColor = MotoChatColors.Text
                    ),
                    title = { MotoChatAppBarTitle() },
                    actions = {
                        IconButton(onClick = {
                            nightMapEnabled = !nightMapEnabled
                            mapPreferences.edit().putBoolean("night_map", nightMapEnabled).apply()
                        }) {
                            Text(
                                text = if (nightMapEnabled) "☀" else "☾",
                                fontSize = 24.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.semantics {
                                    contentDescription = if (nightMapEnabled) "Mostra mappa chiara" else "Mostra mappa notturna"
                                }
                            )
                        }

                        Box {
                            IconButton(onClick = { showMoreMenu = true }) {
                                Icon(Icons.Default.MoreVert, contentDescription = "Altre opzioni")
                            }
                            DropdownMenu(expanded = showMoreMenu,
                                onDismissRequest = { showMoreMenu = false }) {
                                NavigationOverflowMenuItems(
                                    onDismissMenu = { showMoreMenu = false },
                                    onOpenCoffee = { showCoffeeDialog = true },
                                    onOpenOfflineMaps = { showOfflineDialog = true },
                                    onOpenAiTest = {
                                        onAiRefreshModel()
                                        showAiTestDialog = true
                                    },
                                    onOpenRoadDnaKeys = { showRoadDnaKeysDialog = true },
                                    onOpenDiagnostics = { showDiagnosticsDialog = true },
                                    onExportDiagnostics = onExportDiagnostics,
                                    onOpenInfo = { showInfoDialog = true },
                                    c7Enabled = aiTestUiState.c7Enabled,
                                    canSwitchNlu = !isNavigating && !isLoading &&
                                        !aiTestUiState.isGenerating && !aiTestUiState.isRecordingAudio,
                                    onNluModeChange = onAiNluModeChange
                                )
                            }
                        }
                    }
                )
            }
        }
    ) { padding ->
        Column(modifier = Modifier.padding(padding).fillMaxSize()) {
            if (routePreview != null) {
                val selectedRoute = routeOptions.getOrNull(selectedRouteIndex)
                // Extract route vertices only when the selected route changes, not on every 5 Hz GPS tick.
                val fallbackOrigin = if (selectedRoute == null && !isNavigating) currentLocation else null
                val activePoints = activeRouteOverview?.points
                val geoPoints = remember(selectedRoute, routePreview, fallbackOrigin, isNavigating, activePoints) {
                    if (isNavigating) activePoints.orEmpty().map {
                        GeoPoint(it.latitudeE6 / 1e6, it.longitudeE6 / 1e6)
                    } else extractGeoPoints(selectedRoute, fallbackOrigin, routePreview)
                }
                var overviewFit by remember(isNavigating) { mutableIntStateOf(0) }

                val previewMap: @Composable (Modifier) -> Unit = { layoutModifier ->
                Card(
                    shape = RoundedCornerShape(24.dp),
                    border = BorderStroke(1.dp, MotoChatColors.Outline),
                    colors = CardDefaults.cardColors(containerColor = MotoChatColors.SurfaceRaised),
                    modifier = layoutModifier
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .clipToBounds()
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                    RouteMapView(
                        nightMode = nightMapEnabled,
                        geoPoints = geoPoints,
                        routeFitKey = if (isNavigating)
                            "active:${activeRouteOverview?.routeToken}:${activeRouteOverview?.routeGeneration}:$overviewFit"
                        else selectedRoute?.let { it.id + ":" + it.rawRouteJson.optString("route_id") }
                            ?: routeAccessIssue?.let { issue ->
                                "access:${issue.target.latitude}:${issue.target.longitude}:" +
                                    "${issue.roadCandidate}:${roadDnaAreaAccesses.hashCode()}"
                            } ?: "preview-without-route",
                        accessFocusPoints = if (isNavigating) emptyList() else routeAccessIssue?.let { issue ->
                            buildList {
                                add(GeoPoint(issue.target.latitude, issue.target.longitude))
                                issue.roadCandidate?.let { add(GeoPoint(it.latitude, it.longitude)) }
                                roadDnaAreaAccesses.take(6).forEach {
                                    add(GeoPoint(it.latitude, it.longitude))
                                }
                            }
                        }.orEmpty(),
                        currentLocation = currentLocation,
                        destinationLocation = if (isNavigating) activeRouteOverview?.destination?.let {
                            it.latitude to it.longitude
                        } else Pair(routePreview.latitude, routePreview.longitude),
                        waypoints = if (isNavigating) activeRouteOverview?.pending.orEmpty() else routeWaypoints,
                        waypointNumberOffset = if (isNavigating) activeRouteOverview?.completedCount ?: 0 else 0,
                        roadsideProposal = if (isNavigating) null else routeAccessIssue?.roadCandidate,
                        areaAccesses = if (!isNavigating && routeAccessIssue != null) roadDnaAreaAccesses else emptyList(),
                        onWaypointLongPress = if (!isNavigating) { lat, lon ->
                            onAddWaypoint(PlaceSearchResult(
                                "Tappa sulla mappa",
                                String.format("Lat: %.4f, Lon: %.4f", lat, lon),
                                "Mappa", lat, lon))
                        } else null,
                        modifier = Modifier.fillMaxSize()
                    )
                    if (isNavigating && !hasArrived) {
                        OutlinedButton(onClick = { overviewFit++ },
                            enabled = geoPoints.size >= 2,
                            modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                            colors = ButtonDefaults.outlinedButtonColors(containerColor = MotoChatColors.Surface)) {
                            Text("Mostra tutto")
                        }
                    }
                    if (hasArrived) {
                        Surface(
                            modifier = Modifier.align(Alignment.TopCenter)
                                .padding(top = 12.dp, start = 12.dp, end = 12.dp),
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            tonalElevation = 4.dp
                        ) {
                            Text(
                                "🏁 Destinazione raggiunta",
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                    }
                }

                }
                // A single scroll owner for preview content. Fixed controls
                // must not consume the height of a nested weighted route list.
                val previewScroll = rememberScrollState()
                LaunchedEffect(routePreview, isNavigating) {
                    previewScroll.scrollTo(0)
                }
                val routeWeather = rememberRouteWeather(
                    if (isLoading || isNavigating) emptyList() else routeOptions
                )
                val previewDetails: @Composable (Modifier) -> Unit = { layoutModifier ->
                Column(
                    modifier = layoutModifier
                        .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                        .background(MotoChatColors.Surface)
                        .verticalScroll(previewScroll)
                        .padding(top = 8.dp, bottom = 8.dp)
                ) {
                    if (isDownloadingMap) {
                        MapDownloadProgressBox(
                            downloadStatus = downloadStatus,
                            downloadProgress = downloadProgress,
                            onCancelDownload = onCancelDownload
                        )
                    }

                    if (isNavigating) {
                        if (localRenderFrame != null) {
                            Button(onClick = { showFullNavigation = true },
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                                Text("Navigazione a schermo intero")
                            }
                        }
                        if (!hasArrived) {
                            OutlinedButton(onClick = onOpenActiveItinerary,
                                enabled = !isLoading && !activeItineraryBusy,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
                                    .heightIn(min = 48.dp)) {
                                Text("Modifica itinerario")
                            }
                        }
                        if (!hasArrived && nextWaypointToSkip != null) {
                            var confirmSkip by remember(nextWaypointToSkip) {
                                mutableStateOf(false)
                            }
                            OutlinedButton(
                                onClick = { confirmSkip = true },
                                enabled = !isLoading,
                                modifier = Modifier.fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 4.dp)
                                    .heightIn(min = 48.dp)
                            ) {
                                Text("Salta prossima tappa")
                            }
                            if (confirmSkip) {
                                CenteredSettingsDialog(
                                    onDismissRequest = { confirmSkip = false },
                                    title = { Text("Saltare questa tappa?") },
                                    text = {
                                        Text("Saltare \"${nextWaypointToSkip.name}\"? " +
                                            "Valhalla ricalcolerà il percorso verso la tappa " +
                                            "successiva o la destinazione finale. " +
                                            "Le altre tappe resteranno anche nei percorsi non circolari.")
                                    },
                                    confirmButton = {
                                        TextButton(onClick = {
                                            confirmSkip = false
                                            onSkipNextWaypoint()
                                        }) { Text("Salta tappa") }
                                    },
                                    dismissButton = {
                                        TextButton(onClick = { confirmSkip = false }) {
                                            Text("Annulla")
                                        }
                                    }
                                )
                            }
                        }
                        if (routePreview.displayArea == "Tour circolare" && !hasArrived) {
                            OutlinedButton(
                                onClick = onPauseTour,
                                enabled = !isLoading,
                                modifier = Modifier.fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 4.dp)
                                    .heightIn(min = 48.dp)
                            ) {
                                Icon(Icons.Default.Check, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Pausa tour (riprendi più tardi)")
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(if (isNavigating) "ITINERARIO ATTIVO" else "VARIANTI DI PERCORSO",
                                style = MaterialTheme.typography.labelSmall,
                                color = MotoChatColors.TextMuted)
                            Text(
                                routingSource ?: if (isLoading) "Calcolo Valhalla"
                                    else "Valhalla non disponibile",
                                style = MaterialTheme.typography.labelSmall,
                                color = MotoChatColors.Green
                            )
                        }
                        if (!isLoading && !isNavigating) {
                            RouteWeatherAction(routeWeather)
                        }
                    }

                    if (isNavigating) {
                        Text("Destinazione: ${activeRouteOverview?.destination?.name ?: routePreview.name}",
                            modifier = Modifier.padding(horizontal = 16.dp),
                            style = MaterialTheme.typography.bodyMedium)
                        activeRouteOverview?.let { overview ->
                            Text("Percorso dall'ultimo calcolo: " +
                                String.format(java.util.Locale.ITALY, "%.1f km", overview.totalDistanceM / 1000.0),
                                modifier = Modifier.padding(horizontal = 16.dp),
                                style = MaterialTheme.typography.bodySmall)
                        }
                        nextWaypointToSkip?.let { next ->
                            Text("Prossima tappa: ${next.name}", modifier = Modifier.padding(horizontal = 16.dp))
                        }
                    } else if (isLoading) {
                        Box(modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    } else if (routeOptions.isNotEmpty()) {
                        routeOptions.forEachIndexed { index, option ->
                            val isSelected = index == selectedRouteIndex
                            val mins = option.durationSeconds / 60
                            val km = String.format("%.1f", option.distanceMeters / 1000.0)
                            Surface(
                                modifier = Modifier.fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 5.dp)
                                    .selectable(selected = isSelected, onClick = { onRouteOptionSelect(index) }),
                                shape = RoundedCornerShape(16.dp),
                                color = if (isSelected) MotoChatColors.GreenSoft
                                    else MotoChatColors.SurfaceRaised,
                                border = BorderStroke(
                                    if (isSelected) 1.5.dp else 1.dp,
                                    if (isSelected) MotoChatColors.Green else MotoChatColors.Outline
                                )
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(option.name,
                                            modifier = Modifier.weight(1f),
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MotoChatColors.Text)
                                        if (isSelected) {
                                            Spacer(Modifier.width(8.dp))
                                            Icon(Icons.Default.Check,
                                                contentDescription = "Selezionato",
                                                tint = MotoChatColors.Green)
                                        }
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text("$mins min",
                                            style = MaterialTheme.typography.headlineSmall)
                                        Text("$km km",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MotoChatColors.TextMuted)
                                    }
                                    if (option.exceedsAiDuration) {
                                        Text("Durata stimata superiore al limite richiesto di ${option.aiMaxDurationMin} min (senza soste).",
                                            style = MaterialTheme.typography.bodySmall, color = MotoChatColors.Warning)
                                    }
                                    option.aiWeatherNotice?.let { notice ->
                                        Text(notice, style = MaterialTheme.typography.bodySmall,
                                            color = if (option.aiWeatherCaution) MotoChatColors.Warning else MotoChatColors.TextMuted)
                                    }
                                    val metrics = option.explorerMetrics
                                    if (metrics != null) {
                                        Text("MotoScore indicativo: ${metrics.score}/100",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MotoChatColors.Green)
                                        Text("${metrics.curves} curve · ${metrics.hairpins} tornanti stimati" +
                                            " · ripetizioni ~${metrics.repeatedPercent}%",
                                            style = MaterialTheme.typography.bodySmall)
                                        Text("Dislivello: " + (metrics.ascentMeters?.let { "+$it m" } ?: "n.d.") +
                                            " · Luoghi vicini: " + (metrics.touristPlaces?.toString() ?: "n.d."),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MotoChatColors.TextMuted)
                                    } else if (isSelected && selectedTerrain != null) {
                                        Text("Road DNA · " + selectedTerrain.curves.index +
                                            " · " + selectedTerrain.curves.total +
                                            " curve stimate",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MotoChatColors.Green)
                                    }
                                    routeWeather.profiles.getOrNull(index)?.let { profile ->
                                        RouteWeatherIndicators(profile, index == routeWeather.best)
                                    }
                                }
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                routePreviewError ?: if (valhallaInstalledBytes == 0L)
                                    "Nessun grafo Valhalla installato. Il pacchetto .motomap.zip mostra le strade sull'ESP32, ma non calcola itinerari."
                                else "Nessun percorso stradale calcolato. Controlla che la destinazione sia coperta dal grafo Valhalla.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                            Text(
                                "I marcatori sulla mappa indicano solo partenza e destinazione: non sono un itinerario.",
                                style = MaterialTheme.typography.bodySmall
                            )
                            if (valhallaInstalledBytes == 0L) {
                                OutlinedButton(onClick = { showOfflineDialog = true }) {
                                    Text("Installa grafo Valhalla")
                                }
                            }
                            if (routeAccessIssue != null && !isNavigating) {
                                val issue = routeAccessIssue
                                Text(
                                    if (issue.waypointIndex == null) "Destinazione: ${issue.target.name}"
                                    else "Tappa ${issue.waypointIndex + 1}: ${issue.target.name}",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MotoChatColors.Text
                                )
                                issue.roadCandidate?.let { candidate ->
                                    Text("Punto stradale proposto sulla mappa, a circa ${candidate.distanceToAreaMeters} m. " +
                                        "Non è un parcheggio né un ingresso verificato. Controlla prima di confermare.",
                                        style = MaterialTheme.typography.bodySmall)
                                    Button(onClick = { onConfirmRouteAccess(true, null) },
                                        enabled = !isLoading,
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                                        Text("Conferma punto stradale")
                                    }
                                }
                                OutlinedButton(onClick = onSearchRouteAccesses,
                                    enabled = geoapifyConfigured && !roadDnaAreaAccessLoading && !isLoading,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                                    Text("Cerca parcheggi / accessi online")
                                }
                                if (!geoapifyConfigured) Text("Configura Geoapify in API Road DNA per cercare accessi online.",
                                    style = MaterialTheme.typography.bodySmall)
                                if (roadDnaAreaAccessLoading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                roadDnaAreaAccessError?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                                roadDnaAreaAccesses.take(6).forEach { access ->
                                    OutlinedButton(onClick = { onConfirmRouteAccess(false, access) },
                                        enabled = !isLoading,
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                                        Text("Conferma ${access.name} · ${access.distanceMeters} m")
                                    }
                                }
                                Text("La tappa originale non verrà sostituita senza conferma. Valhalla verificherà l'intero percorso.",
                                    style = MaterialTheme.typography.bodySmall)
                            }
                            OutlinedButton(onClick = { onRouteSelected(routePreview) }) {
                                Text(if (routePreviewError?.startsWith("Explorer:") == true)
                                    "Calcola tour singolo (anche online)" else "Riprova calcolo percorso")
                            }
                        }
                    }

                    if (routePreview.displayArea == "Tour circolare" && !isNavigating) {
                        OutlinedButton(
                            onClick = {
                                savedTourName = ""
                                showSaveCircularDialog = true
                            },
                            enabled = !isLoading && selectedRoute != null,
                            modifier = Modifier.fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Default.Check, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Salva questo tour")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { showRoutePreferencesDialog = true },
                            enabled = !isNavigating,
                            modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = MotoChatColors.SurfaceRaised,
                                contentColor = MotoChatColors.Text
                            ),
                            border = BorderStroke(1.dp, MotoChatColors.Outline)
                        ) {
                            Icon(Icons.Default.Settings, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Opzioni", style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = { showWaypointsSheet = true },
                            enabled = !isNavigating,
                            modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = MotoChatColors.SurfaceRaised,
                                contentColor = MotoChatColors.Text
                            ),
                            border = BorderStroke(1.dp, MotoChatColors.Outline)
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Tappe (${routeWaypoints.size})",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1)
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            showRoadDnaDialog = true
                            // Trigger offline Road DNA analysis when summary is missing (not tied to online results).
                            if (roadDnaSummary == null && !roadDnaLoading) {
                                onRoadDnaAnalyze()
                            }
                        },
                        enabled = !isNavigating && !isLoading &&
                            routeOptions.getOrNull(selectedRouteIndex) != null,
                        modifier = Modifier.fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .heightIn(min = 52.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = MotoChatColors.SurfaceRaised,
                            contentColor = MotoChatColors.Green
                        ),
                        border = BorderStroke(1.dp, MotoChatColors.Outline)
                    ) {
                        Icon(Icons.Default.Search, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Road DNA · Guida e luoghi", style = MaterialTheme.typography.labelMedium)
                    }

                }

                }
                // Reserve the primary action before sharing remaining height
                // between the map and scrollable details.
                val previewAction: @Composable () -> Unit = {
                Column(Modifier.fillMaxWidth().background(MotoChatColors.Surface)) {
                    if (isNavigating) {
                        Button(
                            onClick = onStopNavigation,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                                .height(56.dp)
                        ) {
                            Text(if (hasArrived) "Concludi percorso"
                                else "Termina Navigazione",
                                style = MaterialTheme.typography.titleMedium)
                        }
                    } else {
                        if (c7StopPending) {
                            Text("Sosta C7 richiesta: selezionala prima di avviare.",
                                modifier = Modifier.padding(horizontal = 16.dp))
                            OutlinedButton(onClick = { showWaypointsSheet = true },
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                                Text("Cerca sosta richiesta")
                            }
                        }
                        Button(
                            onClick = {
                                corridorCheckRequest = routePreview
                            },
                            enabled = selectedRoute != null && geoPoints.size >= 2 && !isLoading && !c7StopPending && corridorCheckRequest==null,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                                .height(56.dp)
                        ) {
                            Text(if(corridorCheckRequest!=null) "VERIFICA COPERTURA..." else "AVVIA NAVIGAZIONE", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
                }
                AdaptiveTwoPane(
                    modifier = Modifier.fillMaxSize(),
                    primary = previewMap,
                    secondary = { modifier, wide ->
                        Column(modifier) {
                            if (!wide) HorizontalDivider()
                            if (wideRouteOptions && showRoutePreferencesDialog && !isNavigating) {
                                RoutePreferencesContent(routePreferences, onRoutePreferencesChange,
                                    Modifier.weight(1f).fillMaxWidth(),
                                    onClose = { showRoutePreferencesDialog = false })
                            } else previewDetails(Modifier.weight(1f).fillMaxWidth())
                            previewAction()
                        }
                    }
                )
            } else {
                val homeControls: @Composable () -> Unit = {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = { showRoutePreferencesDialog = true },
                        enabled = !isNavigating && !isLoading,
                        modifier = Modifier.weight(1.1f).heightIn(min = 48.dp),
                        shape = RoundedCornerShape(16.dp),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Profilo di guida", style = MaterialTheme.typography.labelSmall)
                            Text(
                                com.motogps.android.ai.C7ProfilePolicy.label(defaultRoutePreferences.style),
                                style = MaterialTheme.typography.labelMedium,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                        }
                    }
                    val statusColor = if (displayConnected) MotoChatColors.Green else MotoChatColors.Warning
                    OutlinedButton(
                        onClick = { onConnectRequest() },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, MotoChatColors.Outline),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = MotoChatColors.SurfaceRaised,
                            contentColor = MotoChatColors.Text
                        ),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(7.dp).background(statusColor, RoundedCornerShape(4.dp)))
                                Spacer(Modifier.width(5.dp))
                                Text("ESP32", style = MaterialTheme.typography.labelSmall)
                            }
                            Text(connectionState, style = MaterialTheme.typography.labelMedium,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                    }
                }
                OutlinedButton(
                    onClick = {
                        showRoadDnaDialog = false
                        showRoadDnaResults = false
                        zoneMapMode = true
                        nearbySearchMode = true
                        zoneSearchStarted = true
                        onlineSuggestionsForMap = emptyList()
                        selectedOnlineSuggestion = null
                        selectedNearbyOffline = null
                        selectedOnlineRoadDnaAccess = null
                        zoneMapRef = null
                        onRoadDnaZoneClear()
                        showOnlineSuggestionsMap = false
                        showRoadDnaCenterPicker = false
                        showRoadDnaSearchParams = true
                        zonePickedCenter = null
                        gpsMapRecenterId++
                        onRoadDnaNearbySearch(zoneRadiusKm, zoneCategoryId)
                    },
                    enabled = !isNavigating && !isLoading,
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .heightIn(min = 56.dp),
                    shape = RoundedCornerShape(28.dp),
                    border = BorderStroke(1.dp, MotoChatColors.Outline),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = MotoChatColors.Surface,
                        contentColor = MotoChatColors.Green
                    )
                ) {
                    Icon(Icons.Default.Place, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Cerca intorno a me · GPS",
                        style = MaterialTheme.typography.labelLarge)
                }
                if (!isNavigating) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 56.dp),
                            shape = RoundedCornerShape(28.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = MotoChatColors.Surface,
                                unfocusedContainerColor = MotoChatColors.Surface,
                                focusedBorderColor = MotoChatColors.Green,
                                unfocusedBorderColor = MotoChatColors.Outline
                            ),
                            placeholder = { Text("Cerca indirizzo o inserisci coordinate GPS") },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            trailingIcon = {
                                IconButton(onClick = {
                                    focusManager.clearFocus()
                                    if (searchQuery.isNotBlank()) {
                                        onSearch(searchQuery)
                                    }
                                }) {
                                    Icon(Icons.Default.Search, contentDescription = "Cerca")
                                }
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = {
                                focusManager.clearFocus()
                                if (searchQuery.isNotBlank()) {
                                    onSearch(searchQuery)
                                }
                            })
                        )
                        AiVoiceSearchButton(
                            modelState = aiTestUiState.modelState,
                            onClick = {
                                contextVoiceAnchor = null
                                focusManager.clearFocus()
                                val granted = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO
                                ) == PackageManager.PERMISSION_GRANTED
                                if (granted) {
                                    voiceSheetNeedsPermission = false
                                    showAiVoiceSheet = true
                                    onAiStartVoiceSheet(false)
                                } else {
                                    aiMicPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            }
                        )
                    }
                }

                if (pausedTour != null) {
                    Card(
                        modifier = Modifier.fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, MotoChatColors.Green.copy(alpha = 0.45f)),
                        colors = CardDefaults.cardColors(
                            containerColor = MotoChatColors.SurfaceRaised
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                if (pausedTour.paused) "Tour in pausa"
                                else "Tour interrotto: ripristino disponibile",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                "${pausedTour.completedStops}/${pausedTour.stops.size} tappe completate. " +
                                    "La rotta restante verrà ricalcolata con Valhalla.",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(
                                    onClick = onPreviewResumeTour,
                                    enabled = currentLocation != null && !isLoading
                                ) {
                                    Text("Riprendi da qui")
                                }
                                TextButton(onClick = onDiscardPausedTour) {
                                    Text("Abbandona tour")
                                }
                            }
                        }
                    }
                }

                if (isDownloadingMap) {
                    MapDownloadProgressBox(
                        downloadStatus = downloadStatus,
                        downloadProgress = downloadProgress,
                        onCancelDownload = onCancelDownload
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                if (isLoading) {
                    Box(modifier = Modifier.height(60.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else if (searchResults.isNotEmpty()) {
                    Text(
                        text = "Risultati di ricerca:",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                    val firstResult = remember { BringIntoViewRequester() }
                    // Only when results appear. Never pull the user back during list updates.
                    LaunchedEffect(firstResult) {
                        withFrameNanos { }
                        firstResult.bringIntoView()
                    }
                    Column(modifier = Modifier.fillMaxWidth()) {
                        searchResults.forEachIndexed { index, place ->
                            ListItem(
                                headlineContent = { Text(place.name) },
                                supportingContent = {
                                    val subtitle = listOf(place.photonKind, place.displayArea, place.address,
                                        place.distanceLabel, place.searchSource).filter { it.isNotBlank() }
                                        .joinToString(" · ")
                                    Text(subtitle)
                                },
                                modifier = Modifier
                                    .then(if (index == 0) Modifier.bringIntoViewRequester(firstResult) else Modifier)
                                    .clickable { onRouteSelected(place) }
                            )
                            HorizontalDivider()
                        }
                    }
                }

                }
                val homeMap: @Composable (Modifier) -> Unit = { layoutModifier ->
                Card(
                    shape = RoundedCornerShape(24.dp),
                    border = BorderStroke(1.dp, MotoChatColors.Outline),
                    colors = CardDefaults.cardColors(
                        containerColor = MotoChatColors.SurfaceRaised
                    ),
                    modifier = layoutModifier
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .clipToBounds()
                ) {
                    MainMapView(
                        nightMode = nightMapEnabled,
                        currentLocation = currentLocation,
                        destinationLocation = longPressDestination,
                        centerTrigger = centerOnLocationTrigger,
                        onMapLongPress = { lat, lon ->
                            longPressDestination = Pair(lat, lon)
                            val place = PlaceSearchResult(
                                name = "Punto sulla mappa",
                                address = String.format("Lat: %.4f, Lon: %.4f", lat, lon),
                                displayArea = "Mappa",
                                latitude = lat,
                                longitude = lon
                            )
                            onRouteSelected(place)
                        },
                        onMapViewReady = { mapView ->
                            activeMapView = mapView
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
                }
                val homeActions: @Composable () -> Unit = {
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .background(MotoChatColors.Surface)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            focusManager.clearFocus()
                            onStartFreeNavigation()
                        },
                        enabled = !isLoading && !isNavigating && !isDownloadingMap &&
                            !photonImporting && !valhallaImporting,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shape = RoundedCornerShape(28.dp)
                    ) { Text("Navigazione libera", style = MaterialTheme.typography.labelLarge) }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { showCircularTourDialog = true },
                            enabled = !isLoading && !isNavigating && currentLocation != null,
                            modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                            shape = RoundedCornerShape(28.dp)
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Crea tour", style = MaterialTheme.typography.labelLarge)
                        }
                        OutlinedButton(
                            onClick = { showSavedToursDialog = true },
                            modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                            shape = RoundedCornerShape(28.dp),
                            border = BorderStroke(1.dp, MotoChatColors.Outline),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = MotoChatColors.SurfaceRaised,
                                contentColor = MotoChatColors.Text
                            )
                        ) {
                            Text("Tour salvati (${savedCircularTours.size})",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { centerOnLocationTrigger++ },
                            modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, MotoChatColors.Outline),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = MotoChatColors.Background,
                                contentColor = MotoChatColors.Green
                            )
                        ) {
                            Icon(Icons.Default.Place, contentDescription = null,
                                modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("La mia posizione",
                                style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { showOfflineDialog = true },
                            modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, MotoChatColors.Outline),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = MotoChatColors.Background,
                                contentColor = MotoChatColors.Green
                            )
                        ) {
                            Icon(Icons.Default.Place, contentDescription = null,
                                modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Mappe offline",
                                style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                    }
                }
                }
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    if (maxWidth > maxHeight && maxWidth >= 480.dp) {
                        AdaptiveTwoPane(
                            modifier = Modifier.fillMaxSize(), fraction = 0.46f,
                            minimum = 230.dp, maximum = 420.dp,
                            primary = homeMap,
                            secondary = { modifier, _ ->
                                Column(modifier.verticalScroll(rememberScrollState())) {
                                    homeControls()
                                    homeActions()
                                }
                            }
                        )
                    } else {
                        val controlsHeight = maxHeight * 0.43f
                        Column(Modifier.fillMaxSize()) {
                            Column(Modifier.fillMaxWidth().heightIn(max = controlsHeight)
                                .verticalScroll(rememberScrollState())) { homeControls() }
                            homeMap(Modifier.weight(1f).fillMaxWidth())
                            homeActions()
                        }
                    }
                }
            }
        }
    }
}