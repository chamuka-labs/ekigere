package io.github.chamukalabs.ekigere.ui.map

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.RectF
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.chamukalabs.ekigere.EkigereApp
import io.github.chamukalabs.ekigere.core.LatLon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style

private val AFRICA = LatLng(2.0, 20.0)
private const val AFRICA_ZOOM = 2.6
private const val PACK_ZOOM = 15.0
private const val TAP_SLOP_DP = 24f

/** The farm map. Works with no land pack and no fix; never goes online. */
@Composable
fun LandMap(app: EkigereApp, controller: MapController, modifier: Modifier = Modifier, status: @Composable () -> Unit = {}) {
    val context = LocalContext.current
    val mapView = remember { newMapView(context) }
    var style by remember { mutableStateOf<Style?>(null) }
    var packRead by remember { mutableStateOf(false) }
    MapViewLifecycle(mapView)
    DisposableEffect(mapView) {
        mapView.getMapAsync { map ->
            setUp(map, controller, context.resources.displayMetrics.density)
            map.setStyle(Style.Builder().fromJson(MapStyle.json())) { style = it }
        }
        onDispose { controller.map = null }
    }
    LaunchedEffect(Unit) {
        controller.landPack = withContext(Dispatchers.IO) { runCatching { LandPackReader.read(app.landPackDir) }.getOrNull() }
        packRead = true
    }
    val loaded = style
    if (loaded != null && packRead) MapLayers(app, controller, loaded, context.resources.displayMetrics.density)
    Box(modifier) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())
        MapControls(controller, status)
    }
}

private fun newMapView(context: Context): MapView {
    MapLibre.getInstance(context.applicationContext)
    MapLibre.setConnected(false)
    return MapView(context).apply { onCreate(null) }
}

private fun setUp(map: MapLibreMap, controller: MapController, density: Float) {
    controller.map = map
    map.uiSettings.setLogoEnabled(false)
    map.uiSettings.setAttributionEnabled(false)
    map.uiSettings.setTiltGesturesEnabled(false)
    map.moveCamera(CameraUpdateFactory.newLatLngZoom(AFRICA, AFRICA_ZOOM))
    map.addOnCameraMoveStartedListener { reason ->
        if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) controller.follow = false
    }
    map.addOnMapClickListener { latLng -> onTap(map, controller, latLng, density) }
    map.addOnMapLongClickListener { latLng ->
        controller.onLongPress(LatLon(latLng.latitude, latLng.longitude))
        true
    }
}

private fun onTap(map: MapLibreMap, controller: MapController, latLng: LatLng, density: Float): Boolean {
    controller.tapHandler?.let {
        it(LatLon(latLng.latitude, latLng.longitude))
        return true
    }
    val at = map.projection.toScreenLocation(latLng)
    val slop = TAP_SLOP_DP * density
    val box = RectF(at.x - slop, at.y - slop, at.x + slop, at.y + slop)
    val observation = map.queryRenderedFeatures(box, Layer.AVOID_POINTS, Layer.OBSERVATIONS).firstNotNullOfOrNull { it.stringId() }
    if (observation != null) {
        controller.onTapObservation(observation)
        return true
    }
    val area = map.queryRenderedFeatures(at, Layer.AREA_FILL).firstNotNullOfOrNull { it.stringId() } ?: return false
    controller.onTapArea(area)
    return true
}

private fun org.maplibre.geojson.Feature.stringId(): String? =
    if (hasNonNullValueForProperty("id")) getStringProperty("id") else null

/** Moves the map view through the screen's lifecycle and unwinds it in order when the map leaves the screen. */
@Composable
private fun MapViewLifecycle(mapView: MapView) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = LocalContext.current
    DisposableEffect(lifecycle, mapView) {
        var started = false
        var resumed = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> if (!started) { mapView.onStart(); started = true }
                Lifecycle.Event.ON_RESUME -> if (!resumed) { mapView.onResume(); resumed = true }
                Lifecycle.Event.ON_PAUSE -> if (resumed) { mapView.onPause(); resumed = false }
                Lifecycle.Event.ON_STOP -> if (started) { mapView.onStop(); started = false }
                else -> Unit
            }
        }
        val memory = lowMemoryCallback(mapView)
        lifecycle.addObserver(observer)
        context.registerComponentCallbacks(memory)
        onDispose {
            context.unregisterComponentCallbacks(memory)
            lifecycle.removeObserver(observer)
            if (resumed) mapView.onPause()
            if (started) mapView.onStop()
            mapView.onDestroy()
        }
    }
}

private fun lowMemoryCallback(mapView: MapView) = object : ComponentCallbacks2 {
    override fun onConfigurationChanged(newConfig: Configuration) = Unit

    @Deprecated("Still sent by Android 12")
    override fun onLowMemory() = mapView.onLowMemory()

    override fun onTrimMemory(level: Int) {
        @Suppress("DEPRECATION")
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) mapView.onLowMemory()
    }
}

/** Moves to the land when there is a pack, without turning off follow: the first fix still brings the map to the walker. */
internal fun initialCamera(controller: MapController) {
    val center = controller.landPack?.let { it.center ?: it.extent.firstOrNull() } ?: return
    controller.map?.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(center.lat, center.lon), PACK_ZOOM))
}
