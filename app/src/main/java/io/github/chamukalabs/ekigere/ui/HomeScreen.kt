package io.github.chamukalabs.ekigere.ui

import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.chamukalabs.ekigere.EkigereApp
import io.github.chamukalabs.ekigere.core.Closing
import io.github.chamukalabs.ekigere.core.TrackPoint
import io.github.chamukalabs.ekigere.core.WalkLoop
import io.github.chamukalabs.ekigere.data.Store
import io.github.chamukalabs.ekigere.record.RecordingService
import io.github.chamukalabs.ekigere.ui.capture.BigButton
import io.github.chamukalabs.ekigere.ui.capture.CameraKeys
import io.github.chamukalabs.ekigere.ui.capture.CameraScreen
import io.github.chamukalabs.ekigere.ui.capture.MarkerPicker
import io.github.chamukalabs.ekigere.ui.capture.ObservationSheet
import io.github.chamukalabs.ekigere.ui.capture.QuietButton
import io.github.chamukalabs.ekigere.ui.capture.VoiceButton
import io.github.chamukalabs.ekigere.ui.map.AreaSheet
import io.github.chamukalabs.ekigere.ui.map.AreaTools
import io.github.chamukalabs.ekigere.ui.map.LandMap
import io.github.chamukalabs.ekigere.ui.map.MapController
import io.github.chamukalabs.ekigere.ui.map.rememberMapController
import io.github.chamukalabs.ekigere.ui.review.ReviewScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val RAIL_WIDTH = 220.dp
private val PANEL_WIDTH = 720.dp

/** Narrow enough to leave the middle of the map, where you are, in view while an outline is walked. */
private val OUTLINE_PANEL_WIDTH = 400.dp
private val GAP = 16.dp

/** Tight, so every button fits the tablet held sideways without scrolling. */
private val RAIL_GAP = 8.dp

/** What is open beside or over the map. */
private sealed interface Panel {
    data object None : Panel
    data object Marker : Panel
    data object Places : Panel
    data class PhotoSet(val id: String) : Panel
    data class Outline(val redrawId: String?) : Panel
    data class Area(val id: String) : Panel
    data class Observation(val id: String) : Panel
    data object Export : Panel
}

private enum class FullScreen { MAP, CAMERA, REVIEW }

@Composable
fun HomeScreen(app: EkigereApp, keys: CameraKeys) {
    var panel by remember { mutableStateOf<Panel>(Panel.None) }
    var screen by remember { mutableStateOf(FullScreen.MAP) }
    var cameraSet by remember { mutableStateOf<String?>(null) }
    // Over the outline, not in place of it: a gate is marked while the fence line is walked.
    var markerOverOutline by remember { mutableStateOf(false) }
    val open: (Panel) -> Unit = { if (it == Panel.Marker && panel is Panel.Outline) markerOverOutline = true else panel = it }
    val controller = rememberMapController(app)
    controller.onTapObservation = { if (panel !is Panel.Outline) panel = Panel.Observation(it) }
    controller.onTapArea = { if (panel !is Panel.Outline) panel = Panel.Area(it) }
    KeepScreenOnWhileOpen()
    // The compass takes a moment to settle, so it runs before a note or photo needs it.
    DisposableEffect(app) {
        app.compass.acquire(app)
        onDispose { app.compass.release(app) }
    }
    BackHandler(screen != FullScreen.MAP || (panel != Panel.None && panel !is Panel.Outline)) {
        if (screen != FullScreen.MAP) screen = FullScreen.MAP else panel = Panel.None
    }

    Box(Modifier.fillMaxSize().background(LandColors.PAPER)) {
        Row(Modifier.fillMaxSize().safeDrawingPadding()) {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                LandMap(app, controller, Modifier.fillMaxSize()) { WalkStatus(app, Modifier.widthIn(max = 560.dp)) }
                OpenPanel(app, controller, panel, { cameraSet = it; screen = FullScreen.CAMERA }) { panel = it }
                if (markerOverOutline) OpenPanel(app, controller, Panel.Marker, {}) { markerOverOutline = false }
            }
            Rail(app, onCamera = { cameraSet = null; screen = FullScreen.CAMERA }, onReview = { screen = FullScreen.REVIEW }, open)
        }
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

@Composable
private fun Rail(app: EkigereApp, onCamera: () -> Unit, onReview: () -> Unit, open: (Panel) -> Unit) {
    val state by app.store.state.collectAsStateWithLifecycle()
    Column(
        Modifier.width(RAIL_WIDTH).fillMaxHeight().verticalScroll(rememberScrollState()).padding(GAP),
        verticalArrangement = Arrangement.spacedBy(RAIL_GAP),
    ) {
        val wide = Modifier.fillMaxWidth()
        BigButton("Photo", onCamera, wide.heightIn(min = 104.dp))
        VoiceButton(app.voice, wide)
        BigButton("Marker", { open(Panel.Marker) }, wide.heightIn(min = 76.dp))
        BigButton("Areas", { open(Panel.Places) }, wide.heightIn(min = 76.dp))
        if (state.openWalk == null) {
            BigButton("Start walk", { RecordingService.startWalk(app) }, wide.heightIn(min = 76.dp), container = LandColors.BRAND_GREEN)
            QuietButton("Review", onReview, wide)
            QuietButton("Export", { open(Panel.Export) }, wide)
        } else {
            EndWalkButton(app, wide) { open(Panel.Area(it)) }
        }
    }
}

@Composable
private fun EndWalkButton(app: EkigereApp, modifier: Modifier, onArea: (String) -> Unit) {
    var asking by remember { mutableStateOf(false) }
    QuietButton("End walk", { asking = true }, modifier)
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
        title = { Text("End this walk?") },
        text = { Text(if (isLoop) "Everything is already saved. This walk came back to its start, so it can also become an area." else "Everything recorded so far is already saved.") },
        confirmButton = {
            BigButton("End walk", end)
            if (isLoop) BigButton("End and save as an area", { saveLoop(app, track)?.let(onArea); end() }, container = LandColors.BRAND_GREEN)
        },
        dismissButton = { QuietButton("Keep walking", { asking = false }) },
    )
}

private fun saveLoop(app: EkigereApp, track: List<TrackPoint>): String? {
    val walkId = track.firstOrNull()?.walkId ?: return null
    val ready = WalkLoop.close("", track) as? Closing.Ready ?: return null
    return Store.newId().also { app.store.record(WalkLoop.event(it, walkId, ready)) }
}

@Composable
private fun BoxScope.OpenPanel(app: EkigereApp, controller: MapController, panel: Panel, onSetPhotos: (String) -> Unit, show: (Panel) -> Unit) {
    if (panel == Panel.None) return
    val close = { show(Panel.None) }
    Box(
        Modifier.align(Alignment.BottomStart).padding(GAP).widthIn(max = if (panel is Panel.Outline) OUTLINE_PANEL_WIDTH else PANEL_WIDTH)
            .background(LandColors.PAPER, RoundedCornerShape(12.dp)).padding(GAP),
    ) {
        when (panel) {
            Panel.None -> Unit
            Panel.Marker -> MarkerPicker(app, close)
            Panel.Places -> PlacesPanel(app, { show(Panel.Outline(null)) }, { show(Panel.Area(it)) }, { show(Panel.PhotoSet(it)) }, close)
            is Panel.PhotoSet -> SetPanel(app, panel.id, { onSetPhotos(panel.id) }, close)
            is Panel.Outline -> AreaTools(app, controller, redrawAreaId = panel.redrawId, onDone = { id ->
                show(id?.let(Panel::Area) ?: Panel.None)
            })
            is Panel.Area -> AreaSheet(app, panel.id, { show(Panel.Outline(panel.id)) }, { show(Panel.PhotoSet(it)) }, close, controller)
            is Panel.Observation -> ObservationSheet(app, panel.id, close)
            Panel.Export -> ExportPanel(app, close)
        }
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
