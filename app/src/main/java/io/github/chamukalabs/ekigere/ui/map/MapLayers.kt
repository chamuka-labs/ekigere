package io.github.chamukalabs.ekigere.ui.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.chamukalabs.ekigere.EkigereApp
import io.github.chamukalabs.ekigere.core.Geo
import io.github.chamukalabs.ekigere.core.LandState
import io.github.chamukalabs.ekigere.core.LatLon
import io.github.chamukalabs.ekigere.core.MarkerType
import io.github.chamukalabs.ekigere.core.ObservationKind
import io.github.chamukalabs.ekigere.core.SuggestionSource
import io.github.chamukalabs.ekigere.core.TrackPoint
import io.github.chamukalabs.ekigere.core.Verdict
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngQuad
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.ImageSource
import java.util.Locale

/** Danger ring around an AVOID marker. */
const val AVOID_RING_M = 30.0

/** The live track is split so each fix only resends the recent stretch, not the whole walk. */
private const val LIVE_TAIL_MAX_POINTS = 500
private const val POSITION_TICK_MS = 1_000L

/** Following from the whole-Africa view would keep the walker as a dot on a continent. */
private const val FOLLOW_MIN_ZOOM = 16.0
private const val IMAGE_SOURCE = "image-src"
private const val AREA_ICON = "pl-"
private const val REF_ICON = "ref-"

@Composable
internal fun MapLayers(app: EkigereApp, controller: MapController, style: Style, density: Float) {
    val state by app.store.state.collectAsStateWithLifecycle()
    val pack = controller.landPack
    LaunchedEffect(style) {
        MapIcons.all(density).forEach { (id, bitmap) -> style.addImage(id, bitmap) }
        initialCamera(controller)
    }
    LaunchedEffect(style, pack) { showPack(style, pack, density) }
    LaunchedEffect(style, pack, controller.selectedImageId) { showImage(style, pack, controller) }
    LaunchedEffect(style, state.areas) { showAreas(style, state, density) }
    LaunchedEffect(style, state.observations, state.suggestions) { showObservations(style, state) }
    OldTracks(app, style, state)
    LiveTrack(app, style, state.openWalk?.id)
    LaunchedEffect(style) {
        snapshotFlow { controller.drawing }.collect { style.set(Src.DRAWING, drawingJson(it)) }
    }
    LaunchedEffect(style) {
        snapshotFlow { controller.ghost }.collect { ghost ->
            style.set(Src.GHOST, ghost?.takeIf { it.size >= 2 }?.let { MapGeometry.collection(listOf(MapGeometry.feature(MapGeometry.lineString(it + it.first())))) } ?: EMPTY_COLLECTION)
        }
    }
    LaunchedEffect(style) {
        while (true) {
            showMe(app, controller, style)
            delay(POSITION_TICK_MS)
        }
    }
}

internal fun Style.set(source: String, json: String) {
    getSourceAs<GeoJsonSource>(source)?.setGeoJson(json)
}

private fun showPack(style: Style, pack: LandPack?, density: Float) {
    val outline = pack?.outline.orEmpty().map { MapGeometry.feature(MapGeometry.lineString(it)) }
    style.set(Src.OUTLINE, MapGeometry.collection(outline))
    val points = pack?.points.orEmpty().mapIndexed { i, p ->
        val icon = "$REF_ICON$i"
        style.addImage(icon, MapIcons.label("+ ${p.name.ifBlank { "Point" }}", density))
        MapGeometry.feature(MapGeometry.point(p.at), mapOf("icon" to icon))
    }
    style.set(Src.REF_POINTS, MapGeometry.collection(points))
}

private suspend fun showImage(style: Style, pack: LandPack?, controller: MapController) {
    if (!controller.imageChosen) {
        controller.selectedImageId = pack?.images?.firstOrNull()?.id
        controller.imageChosen = pack != null
    }
    style.removeLayer(Layer.IMAGE)
    style.getSource(IMAGE_SOURCE)?.let { style.removeSource(it) }
    val image = pack?.images?.firstOrNull { it.id == controller.selectedImageId } ?: return
    val bitmap = withContext(Dispatchers.IO) { LandPackReader.bitmap(image) } ?: return
    val c = image.corners.map { LatLng(it.lat, it.lon) }
    style.addSource(ImageSource(IMAGE_SOURCE, LatLngQuad(c[0], c[1], c[2], c[3]), bitmap))
    style.addLayerAbove(RasterLayer(Layer.IMAGE, IMAGE_SOURCE), Layer.BACKGROUND)
}

private fun showAreas(style: Style, state: LandState, density: Float) {
    val areas = state.areas.values.filter { it.current.outline.size >= 3 }
    val shapes = areas.map { p ->
        MapGeometry.feature(
            MapGeometry.polygon(p.current.outline),
            mapOf("id" to p.id, "status" to p.status.name.lowercase(), "method" to p.current.method.name.lowercase()),
        )
    }
    style.set(Src.AREAS, MapGeometry.collection(shapes))
    val labels = areas.map { p ->
        val icon = "$AREA_ICON${p.id}"
        style.addImage(icon, MapIcons.label("${p.name}, about ${hectares(p.current.areaM2)} ha", density))
        MapGeometry.feature(MapGeometry.point(Geo.centroid(p.current.outline)), mapOf("icon" to icon, "id" to p.id))
    }
    style.set(Src.AREA_LABELS, MapGeometry.collection(labels))
}

private fun showObservations(style: Style, state: LandState) {
    val placed = state.observations.values.filter { it.position != null }
    val (avoid, others) = placed.partition { it.marker == MarkerType.AVOID }
    style.set(Src.OBSERVATIONS, MapGeometry.collection(others.map { o ->
        MapGeometry.feature(MapGeometry.point(o.position!!.point), mapOf("id" to o.id, "icon" to iconFor(o.kind)))
    }))
    style.set(Src.AVOID_POINTS, MapGeometry.collection(avoid.map { o ->
        MapGeometry.feature(MapGeometry.point(o.position!!.point), mapOf("id" to o.id, "icon" to Icon.AVOID))
    }))
    style.set(Src.AVOID_RINGS, MapGeometry.collection(avoid.map { o ->
        MapGeometry.feature(MapGeometry.polygon(MapGeometry.circle(o.position!!.point, AVOID_RING_M)))
    }))
    val flags = state.suggestions.values.filter {
        it.source == SuggestionSource.FLAG && it.at != null && it.decision?.verdict != Verdict.REJECTED
    }
    style.set(Src.FLAGS, MapGeometry.collection(flags.map { MapGeometry.feature(MapGeometry.point(it.at!!), mapOf("id" to it.id, "icon" to Icon.FLAG)) }))
}

private fun iconFor(kind: ObservationKind) = when (kind) {
    ObservationKind.PHOTO -> Icon.PHOTO
    ObservationKind.VOICE -> Icon.VOICE
    ObservationKind.MARKER -> Icon.MARKER
}

@Composable
private fun OldTracks(app: EkigereApp, style: Style, state: LandState) {
    val ids = remember(state.walks, state.openWalk) { state.walks.keys - setOfNotNull(state.openWalk?.id) }
    LaunchedEffect(style, ids) {
        val json = withContext(Dispatchers.IO) {
            MapGeometry.runsCollection(ids.flatMap { MapGeometry.trackRuns(app.store.track(it)) })
        }
        style.set(Src.OLD_TRACKS, json)
    }
}

@Composable
private fun LiveTrack(app: EkigereApp, style: Style, openWalkId: String?) {
    LaunchedEffect(style, openWalkId) {
        var cut = 0
        style.set(Src.LIVE_OLD, EMPTY_COLLECTION)
        app.liveTrack.collect { all ->
            val points = if (openWalkId != null && all.firstOrNull()?.walkId == openWalkId) all else emptyList()
            if (points.size < cut) cut = 0
            if (points.size - cut > LIVE_TAIL_MAX_POINTS) {
                cut = points.size - 1
                style.set(Src.LIVE_OLD, runs(points.subList(0, cut + 1)))
            }
            if (cut == 0) style.set(Src.LIVE_OLD, EMPTY_COLLECTION)
            style.set(Src.LIVE_TAIL, runs(points.subList(cut, points.size)))
        }
    }
}

private fun runs(points: List<TrackPoint>) = MapGeometry.runsCollection(MapGeometry.trackRuns(points))

private fun showMe(app: EkigereApp, controller: MapController, style: Style) {
    val me = app.locator.freshPosition()
    controller.hasFix = me != null
    if (me == null) {
        style.set(Src.ME_DOT, EMPTY_COLLECTION)
        style.set(Src.ME_CIRCLE, EMPTY_COLLECTION)
        return
    }
    style.set(Src.ME_DOT, MapGeometry.collection(listOf(MapGeometry.feature(MapGeometry.point(me.point)))))
    val ring = MapGeometry.circle(me.point, me.accuracyM.toDouble().coerceAtLeast(1.0))
    style.set(Src.ME_CIRCLE, MapGeometry.collection(listOf(MapGeometry.feature(MapGeometry.polygon(ring)))))
    if (!controller.follow) return
    val here = LatLng(me.lat, me.lon)
    val update = if (controller.zoom() < FOLLOW_MIN_ZOOM) CameraUpdateFactory.newLatLngZoom(here, FOLLOW_MIN_ZOOM) else CameraUpdateFactory.newLatLng(here)
    controller.map?.easeCamera(update, POSITION_TICK_MS.toInt())
}

private fun drawingJson(points: List<LatLon>): String {
    if (points.isEmpty()) return EMPTY_COLLECTION
    val dots = points.map { MapGeometry.feature(MapGeometry.point(it)) }
    val line = if (points.size >= 2) listOf(MapGeometry.feature(MapGeometry.lineString(points))) else emptyList()
    return MapGeometry.collection(line + dots)
}

internal fun hectares(areaM2: Double) = "%.1f".format(Locale.US, areaM2 / SQUARE_METRES_PER_HECTARE)

internal const val SQUARE_METRES_PER_HECTARE = 10_000.0
