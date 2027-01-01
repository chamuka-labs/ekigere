package io.github.chamukalabs.ekigere.ui.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.github.chamukalabs.ekigere.EkigereApp
import io.github.chamukalabs.ekigere.core.LatLon
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap

private const val ME_ZOOM = 17.0
private const val FIT_PADDING_PX = 120
private const val SINGLE_POINT_ZOOM = 16.0

/** What the screen asks of the map, and what the map tells back. One per screen. */
class MapController(private val app: EkigereApp) {
    /** When on, the map keeps the own position in the middle. Moving the map by hand turns it off. */
    var follow by mutableStateOf(true)

    /** The land pack image shown, or null for none. Starts on the first image of the pack. */
    var selectedImageId by mutableStateOf<String?>(null)
    internal var imageChosen = false

    var landPack by mutableStateOf<LandPack?>(null)
        internal set

    /** False when the last fix is too old to show as the own position. */
    var hasFix by mutableStateOf(false)
        internal set

    var onTapObservation: (String) -> Unit = {}
    var onTapArea: (String) -> Unit = {}
    var onLongPress: (LatLon) -> Unit = {}

    /** While set, a tap on the map goes here instead of selecting things. Used to draw outlines. */
    internal var tapHandler by mutableStateOf<((LatLon) -> Unit)?>(null)

    /** The outline being walked or drawn. */
    internal var drawing by mutableStateOf<List<LatLon>>(emptyList())

    /** An old outline version shown faintly. */
    internal var ghost by mutableStateOf<List<LatLon>?>(null)

    internal var map: MapLibreMap? = null

    fun centerOnMe() {
        follow = true
        val me = app.locator.freshPosition() ?: return
        map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(me.lat, me.lon), maxOf(ME_ZOOM, zoom())))
    }

    fun show(place: LatLon) {
        follow = false
        map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(place.lat, place.lon), maxOf(ME_ZOOM, zoom())))
    }

    /** Frames the land pack and the areas, or the own position when there is nothing else. */
    fun fitLand() {
        val map = map ?: return
        val points = (landPack?.extent.orEmpty() + app.store.state.value.areas.values.flatMap { it.current.outline })
            .filter(MapGeometry::finite)
        if (points.isEmpty()) return centerOnMe()
        follow = false
        if (points.distinct().size == 1) {
            map.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(points[0].lat, points[0].lon), SINGLE_POINT_ZOOM))
            return
        }
        val bounds = LatLngBounds.Builder().includes(points.map { LatLng(it.lat, it.lon) }).build()
        map.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds, FIT_PADDING_PX))
    }

    internal fun zoom() = map?.cameraPosition?.zoom ?: 0.0
}

@Composable
fun rememberMapController(app: EkigereApp): MapController = remember(app) { MapController(app) }
