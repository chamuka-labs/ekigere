package io.github.chamukalabs.ekigere.ui.map

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.chamukalabs.ekigere.EkigereApp
import io.github.chamukalabs.ekigere.core.Closing
import io.github.chamukalabs.ekigere.core.DraftFile
import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.Geo
import io.github.chamukalabs.ekigere.core.LatLon
import io.github.chamukalabs.ekigere.core.OUTLINE_MAX_ACCURACY_M
import io.github.chamukalabs.ekigere.core.OutlineMethod
import io.github.chamukalabs.ekigere.core.AreaDraft
import io.github.chamukalabs.ekigere.data.Store
import io.github.chamukalabs.ekigere.record.Fix
import io.github.chamukalabs.ekigere.record.RecordingService
import io.github.chamukalabs.ekigere.ui.LandColors
import kotlinx.coroutines.delay
import java.util.Locale

private val BIG_BUTTON = 96.dp
private val BIG_TEXT = 24.sp
private val PANEL_PAD = 20.dp
private val PANEL_GAP = 12.dp
private const val GPS_TICK_MS = 1_000L

/** True when an outline was being walked or drawn when the app last stopped. */
fun hasAreaDraft(app: EkigereApp) = DraftFile(app.filesDir).load() != null

/**
 * Walk, draw or redraw a area outline. [redrawAreaId] adds a new version to that area.
 * [onDone] is called when the tools close, with the area id when an outline was saved.
 */
@Composable
fun AreaTools(
    app: EkigereApp,
    controller: MapController,
    modifier: Modifier = Modifier,
    redrawAreaId: String? = null,
    onDone: (String?) -> Unit = {},
) {
    val file = remember(app) { DraftFile(app.filesDir) }
    var saved by remember { mutableStateOf(file.load()) }
    var draft by remember { mutableStateOf<AreaDraft?>(null) }
    var describing by remember { mutableStateOf<String?>(null) }
    var unsaved by remember { mutableStateOf(false) }
    val update: (AreaDraft?) -> Unit = { next ->
        draft = next
        if (next == null) file.clear() else runCatching { file.save(next) }.onFailure { unsaved = true }.onSuccess { unsaved = false }
        controller.drawing = next?.line.orEmpty()
    }
    DisposableEffect(controller) { onDispose { controller.drawing = emptyList(); controller.tapHandler = null } }
    Surface(modifier, color = LandColors.PAPER, contentColor = LandColors.INK) {
        Column(Modifier.padding(PANEL_PAD).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(PANEL_GAP)) {
            val current = draft
            val pending = saved
            if (unsaved) Text("Storage is full. This outline is not being saved.", fontSize = BIG_TEXT)
            when {
                describing != null -> DescribeForm(app, describing!!) { onDone(describing) }
                current != null -> DraftPanel(app, controller, current, { draft }, update) { closed ->
                    update(null)
                    describing = closed
                }
                pending != null -> ContinueChoice(
                    onContinue = { if (pending.method == OutlineMethod.WALKED) keepRecording(app); saved = null; update(pending) },
                    onDiscard = { file.clear(); saved = null },
                )
                else -> StartChoice(
                    onWalk = { keepRecording(app); update(AreaDraft(redrawAreaId ?: Store.newId(), OutlineMethod.WALKED, redrawAreaId != null)) },
                    onDraw = { update(AreaDraft(redrawAreaId ?: Store.newId(), OutlineMethod.DRAWN, redrawAreaId != null)) },
                    onCancel = { onDone(null) },
                )
            }
        }
    }
}

@Composable
private fun ContinueChoice(onContinue: () -> Unit, onDiscard: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    Text("An unfinished outline was kept.", fontSize = BIG_TEXT)
    BigButton("Continue it", onClick = onContinue)
    ToolButton("Throw it away") { confirm = true }
    if (confirm) Confirm("Throw away the unfinished outline?", "Throw away", onYes = onDiscard) { confirm = false }
}

@Composable
private fun StartChoice(onWalk: () -> Unit, onDraw: () -> Unit, onCancel: () -> Unit) {
    Text("How do you want to make the outline?", fontSize = BIG_TEXT)
    BigButton("Walk the outline", onClick = onWalk)
    ToolButton("Draw it on the map", onClick = onDraw)
    ToolButton("Cancel", onClick = onCancel)
}

/** [onClosed] gets the area id once the outline is in the store. */
@Composable
private fun DraftPanel(app: EkigereApp, controller: MapController, draft: AreaDraft, live: () -> AreaDraft?, update: (AreaDraft?) -> Unit, onClosed: (String) -> Unit) {
    var message by remember { mutableStateOf<String?>(null) }
    var warning by remember { mutableStateOf<Closing.Ready?>(null) }
    var cancel by remember { mutableStateOf(false) }
    val latest by rememberUpdatedState(draft)
    if (draft.method == OutlineMethod.WALKED) WalkInput(app, live, update) { message = it }
    else DrawInput(controller) { at -> update(latest.withDrawnCorner(at)) }
    Text(summary(draft), fontSize = BIG_TEXT)
    message?.let { Text(it, fontSize = 20.sp) }
    Row(horizontalArrangement = Arrangement.spacedBy(PANEL_GAP)) {
        ToolButton(if (draft.method == OutlineMethod.WALKED) "Undo last point" else "Undo last corner") { update(draft.undo()) }
        ToolButton("Close outline") {
            when (val result = draft.close()) {
                is Closing.Rejected -> message = result.message
                is Closing.Ready -> if (result.warning != null) warning = result else onClosed(record(app, draft, result))
            }
        }
        ToolButton("Cancel") { cancel = true }
    }
    warning?.let { ready ->
        Confirm(ready.warning!!, "Close anyway", onYes = { onClosed(record(app, draft, ready)) }) { warning = null }
    }
    if (cancel) Confirm("Throw away this outline?", "Throw away", onYes = { update(null); controller.tapHandler = null }) { cancel = false }
}

@Composable
private fun WalkInput(app: EkigereApp, live: () -> AreaDraft?, update: (AreaDraft?) -> Unit, say: (String) -> Unit) {
    var paused by remember { mutableStateOf(false) }
    val fix by app.locator.fix.collectAsStateWithLifecycle()
    val tick by produceState(0) {
        while (true) {
            delay(GPS_TICK_MS)
            value++
        }
    }
    // Fed by the locator and not by recomposition, which stops while the screen is off.
    DisposableEffect(app) {
        val sink: (Fix) -> Unit = { arrived ->
            val before = live()
            val next = before?.withFix(arrived.position())
            if (!paused && next != null && next != before) update(next)
        }
        app.locator.addSink(sink)
        onDispose { app.locator.removeSink(sink) }
    }
    Text(remember(fix, tick) { gpsLine(app) }, fontSize = 20.sp)
    BigButton("Add corner here") {
        val here = app.locator.freshPosition()
        val next = here?.let { live()?.withCorner(it) }
        if (next == null) say("No corner added. The GPS must be within ${OUTLINE_MAX_ACCURACY_M.toInt()} m. Wait a moment.")
        else { update(next); say("Corner added.") }
    }
    ToolButton(if (paused) "Resume adding points" else "Pause adding points") { paused = !paused }
}

/** A walked outline needs a walk: only the recorder keeps the GPS on with the screen off. */
private fun keepRecording(app: EkigereApp) {
    if (app.store.state.value.openWalk == null) RecordingService.startWalk(app)
}

private fun gpsLine(app: EkigereApp): String {
    val here = app.locator.freshPosition() ?: return "No fresh GPS fix. Points are not being added."
    val within = "%.0f".format(Locale.US, here.accuracyM)
    return if (AreaDraft.usable(here)) "GPS within $within m." else "GPS too rough, within $within m. Points are not being added."
}

@Composable
private fun DrawInput(controller: MapController, onTap: (LatLon) -> Unit) {
    val handler by rememberUpdatedState(onTap)
    DisposableEffect(controller) {
        controller.tapHandler = { handler(it) }
        onDispose { controller.tapHandler = null }
    }
    Text("Tap the map at each corner.", fontSize = BIG_TEXT)
}

private fun summary(draft: AreaDraft): String {
    val corners = draft.points.count { it.corner }
    val area = if (draft.points.size >= 3) ", area about ${acres(draft.areaM2)} acres (${hectares(draft.areaM2)} ha)" else ""
    return "${draft.points.size} points, $corners corners, ${draft.lengthM.toInt()} m$area"
}

internal fun acres(areaM2: Double) = "%.1f".format(Locale.US, areaM2 / Geo.SQUARE_METRES_PER_ACRE)

private fun record(app: EkigereApp, draft: AreaDraft, ready: Closing.Ready): String {
    val accuracy = if (draft.method == OutlineMethod.WALKED) ready.accuracyM else null
    app.store.record(Event.AreaOutlined(draft.areaId, draft.method, ready.outline, accuracy))
    return draft.areaId
}

@Composable
internal fun BigButton(text: String, onClick: () -> Unit) {
    Button(
        onClick,
        Modifier.fillMaxWidth().heightIn(min = BIG_BUTTON),
        colors = ButtonDefaults.buttonColors(containerColor = LandColors.INK, contentColor = LandColors.PAPER),
    ) { Text(text, fontSize = BIG_TEXT) }
}

@Composable
internal fun ToolButton(text: String, onClick: () -> Unit) = MapButton(text, onClick = onClick)

@Composable
internal fun Confirm(question: String, yes: String, onYes: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(question, fontSize = TEXT_SIZE) },
        confirmButton = {
            TextButton({ onDismiss(); onYes() }, Modifier.heightIn(min = TOUCH_MIN)) { Text(yes, fontSize = TEXT_SIZE) }
        },
        dismissButton = {
            TextButton(onDismiss, Modifier.heightIn(min = TOUCH_MIN)) { Text("Go back", fontSize = TEXT_SIZE) }
        },
    )
}
