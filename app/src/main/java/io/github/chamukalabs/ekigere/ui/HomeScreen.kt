package io.github.chamukalabs.ekigere.ui

import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.chamukalabs.ekigere.EkigereApp
import io.github.chamukalabs.ekigere.core.Closing
import io.github.chamukalabs.ekigere.core.TrackPoint
import io.github.chamukalabs.ekigere.core.WalkLoop
import io.github.chamukalabs.ekigere.data.Store
import io.github.chamukalabs.ekigere.record.RecordingService
import io.github.chamukalabs.ekigere.ui.capture.CameraKeys
import io.github.chamukalabs.ekigere.ui.capture.CameraScreen
import io.github.chamukalabs.ekigere.ui.capture.MarkerPicker
import io.github.chamukalabs.ekigere.ui.capture.ObservationSheet
import io.github.chamukalabs.ekigere.ui.capture.VoiceButton
import io.github.chamukalabs.ekigere.ui.map.AreaSheet
import io.github.chamukalabs.ekigere.ui.map.AreaTools
import io.github.chamukalabs.ekigere.ui.map.LandMap
import io.github.chamukalabs.ekigere.ui.map.MapController
import io.github.chamukalabs.ekigere.ui.map.rememberMapController
import io.github.chamukalabs.ekigere.ui.review.ReviewScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val RAIL_WIDTH = 208.dp
private val SHEET_WIDTH = 440.dp

/** From this width the map keeps enough room beside an open panel. Below it, the panel covers the lower part of the map. */
private val WIDE = 1000.dp
private const val LOW_SHEET_SHARE = 0.6f
private val PHOTO_HEIGHT = 96.dp

/** What is open beside the map. */
private sealed interface Panel {
    data object None : Panel
    data object Marker : Panel
    data object Places : Panel
    data class PhotoSet(val id: String) : Panel
    data class Outline(val redrawId: String?) : Panel
    data class Area(val id: String) : Panel
    data class Observation(val id: String) : Panel
    data object Export : Panel
    data object Restore : Panel
    data object Settings : Panel
}

private enum class FullScreen { MAP, CAMERA, REVIEW }

@Composable
fun HomeScreen(app: EkigereApp, keys: CameraKeys) {
    var panel by remember { mutableStateOf<Panel>(Panel.None) }
    var screen by remember { mutableStateOf(FullScreen.MAP) }
    var cameraSet by remember { mutableStateOf<String?>(null) }
    // Over the outline, not in place of it: a gate is marked while the fence line is walked.
    var markerOverOutline by remember { mutableStateOf(false) }
    // Opening anything else would quietly stop the outline that is being walked.
    val open: (Panel) -> Unit = { if (panel !is Panel.Outline) panel = it else if (it == Panel.Marker) markerOverOutline = true }
    val controller = rememberMapController(app)
    controller.onTapObservation = { if (panel !is Panel.Outline) panel = Panel.Observation(it) }
    controller.onTapArea = { if (panel !is Panel.Outline) panel = Panel.Area(it) }
    KeepScreenOnWhileOpen()
    // The compass takes a moment to settle, so it runs before a note or photo needs it.
    DisposableEffect(app) {
        app.compass.acquire(app)
        onDispose { app.compass.release(app) }
    }
    BackHandler(panel != Panel.None) { panel = Panel.None }

    Box(Modifier.fillMaxSize().background(LandColors.PAPER)) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val beside = maxWidth >= WIDE
            val fullHeight = maxHeight
            val sheetWidth = if (beside) SHEET_WIDTH else maxWidth - RAIL_WIDTH
            val showing = panel != Panel.None
            val right = if (beside && showing) SHEET_WIDTH else 0.dp
            // The map keeps its own space in both layouts, or the walker's position would sit behind the panel.
            val below = if (!beside && showing) fullHeight * LOW_SHEET_SHARE else 0.dp
            LandMap(app, controller, Modifier.fillMaxSize().padding(end = RAIL_WIDTH + right, bottom = below)) { WalkStatus(app) }
            // One place for the panel in both layouts, so turning the tablet never closes a half made outline.
            if (panel != Panel.None) {
                val height = if (beside) Modifier.fillMaxHeight() else Modifier.fillMaxHeight(LOW_SHEET_SHARE)
                Surface(Modifier.align(Alignment.BottomEnd).padding(end = RAIL_WIDTH).width(sheetWidth).then(height), color = LandColors.PAPER) {
                    OpenPanel(app, controller, panel, { cameraSet = it; screen = FullScreen.CAMERA }) { panel = it }
                    if (markerOverOutline) {
                        BackHandler { markerOverOutline = false }
                        Surface(Modifier.fillMaxSize(), color = LandColors.PAPER) { MarkerPicker(app) { markerOverOutline = false } }
                    }
                    VerticalDivider(color = LandColors.LINE)
                }
            }
            Row(Modifier.align(Alignment.CenterEnd).fillMaxHeight()) {
                VerticalDivider(color = LandColors.LINE)
                Rail(app, panel, fullHeight, { cameraSet = null; screen = FullScreen.CAMERA }, { screen = FullScreen.REVIEW }, open)
            }
        }
        // Registered after the panels, so back closes what is on top first.
        if (screen != FullScreen.MAP) BackHandler { screen = FullScreen.MAP }
        when (screen) {
            FullScreen.MAP -> Unit
            FullScreen.CAMERA -> CameraScreen(app, app.compass, { screen = FullScreen.MAP }, keys, cameraSet)
            FullScreen.REVIEW -> ReviewScreen(app, { screen = FullScreen.MAP }) { place ->
                screen = FullScreen.MAP
                controller.show(place)
            }
        }
    }
}

/** What records is at the top, the walk in the middle, and what looks back at the bottom. Nothing moves when a walk starts. */
@Composable
private fun Rail(app: EkigereApp, panel: Panel, height: Dp, onCamera: () -> Unit, onReview: () -> Unit, open: (Panel) -> Unit) {
    val state by app.store.state.collectAsStateWithLifecycle()
    val walking = state.openWalk != null
    val outlining = panel is Panel.Outline
    Box(Modifier.width(RAIL_WIDTH).fillMaxHeight().verticalScroll(rememberScrollState())) {
        Column(Modifier.heightIn(min = height).padding(Space.M), verticalArrangement = Arrangement.SpaceBetween) {
            val wide = Modifier.fillMaxWidth()
            Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
                MainButton("Photo", onCamera, wide.heightIn(min = PHOTO_HEIGHT), Icons.CAMERA)
                VoiceButton(app.voice, wide)
                PlainButton("Marker", { open(Panel.Marker) }, wide, Icons.PIN)
                Spacer(Modifier.height(Space.S))
                if (walking) EndWalkButton(app, wide) { open(Panel.Area(it)) }
                else MainButton("Start walk", { RecordingService.startWalk(app) }, wide, Icons.START, container = LandColors.BRAND_GREEN)
            }
            Column(Modifier.padding(top = Space.M), verticalArrangement = Arrangement.spacedBy(Space.S)) {
                HorizontalDivider(color = LandColors.LINE)
                Row(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
                    Tile("Areas", Icons.AREA, { open(Panel.Places) }, Modifier.weight(1f), on = panel is Panel.Places || panel is Panel.Area || panel is Panel.PhotoSet || outlining)
                    Tile("Review", Icons.CHECK, onReview, Modifier.weight(1f), enabled = !walking && !outlining)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
                    Tile("Export", Icons.EXPORT, { open(Panel.Export) }, Modifier.weight(1f), on = panel == Panel.Export, enabled = !walking && !outlining)
                    Tile("Settings", Icons.SETTINGS, { open(Panel.Settings) }, Modifier.weight(1f), on = panel == Panel.Settings, enabled = !outlining)
                }
            }
        }
    }
}

@Composable
private fun EndWalkButton(app: EkigereApp, modifier: Modifier, onArea: (String) -> Unit) {
    var asking by remember { mutableStateOf(false) }
    PlainButton("End walk", { asking = true }, modifier, Icons.STOP)
    if (!asking) return
    val end = {
        app.voice.stop()
        RecordingService.endWalk(app)
        asking = false
    }
    val track = remember { app.liveTrack.value.filter { it.walkId == app.store.state.value.openWalk?.id } }
    val isLoop by produceState(false) { value = withContext(Dispatchers.Default) { WalkLoop.isLoop(track) } }
    AlertDialog(
        onDismissRequest = { asking = false },
        shape = CORNER,
        title = { Text("End this walk?", style = Type.TITLE) },
        text = { Text(if (isLoop) "Everything is saved. You came back to where you started, so this walk can also become an area." else "Everything recorded so far is saved.", style = Type.BODY) },
        confirmButton = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.S)) {
                if (isLoop) MainButton("End and save as an area", { saveLoop(app, track)?.let(onArea); end() }, Modifier.fillMaxWidth(), Icons.AREA, container = LandColors.BRAND_GREEN)
                MainButton("End walk", end, Modifier.fillMaxWidth(), Icons.STOP)
                PlainButton("Keep walking", { asking = false }, Modifier.fillMaxWidth())
            }
        },
    )
}

private fun saveLoop(app: EkigereApp, track: List<TrackPoint>): String? {
    val walkId = track.firstOrNull()?.walkId ?: return null
    val ready = WalkLoop.close("", track) as? Closing.Ready ?: return null
    return Store.newId().also { app.store.record(WalkLoop.event(it, walkId, ready)) }
}

@Composable
private fun OpenPanel(app: EkigereApp, controller: MapController, panel: Panel, onSetPhotos: (String) -> Unit, show: (Panel) -> Unit) {
    val close = { show(Panel.None) }
    val places = { show(Panel.Places) }
    when (panel) {
        Panel.None -> Unit
        Panel.Marker -> MarkerPicker(app, close)
        Panel.Places -> PlacesPanel(app, { show(Panel.Outline(null)) }, { show(Panel.Area(it)) }, { show(Panel.PhotoSet(it)) }, close)
        is Panel.PhotoSet -> SetPanel(app, panel.id, { onSetPhotos(panel.id) }, places, close)
        is Panel.Outline -> AreaTools(app, controller, redrawAreaId = panel.redrawId, onDone = { id -> show(id?.let(Panel::Area) ?: Panel.None) })
        is Panel.Area -> AreaSheet(app, panel.id, { show(Panel.Outline(panel.id)) }, { show(Panel.PhotoSet(it)) }, places, close, controller)
        is Panel.Observation -> ObservationSheet(app, panel.id, close)
        Panel.Export -> ExportPanel(app, { show(Panel.Restore) }, close)
        Panel.Restore -> RestorePanel(app, { show(Panel.Export) }, close)
        Panel.Settings -> SettingsPanel(app, close)
    }
}

/** The tablet is carried with the map open; a screen that locks every minute would make every note a two-hand job. */
@Composable
private fun KeepScreenOnWhileOpen() {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
}
