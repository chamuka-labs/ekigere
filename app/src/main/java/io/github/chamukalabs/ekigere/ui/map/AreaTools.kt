package io.github.chamukalabs.ekigere.ui.map

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.chamukalabs.ekigere.EkigereApp
import io.github.chamukalabs.ekigere.core.AreaDraft
import io.github.chamukalabs.ekigere.core.Closing
import io.github.chamukalabs.ekigere.core.DraftFile
import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.Geo
import io.github.chamukalabs.ekigere.core.LatLon
import io.github.chamukalabs.ekigere.core.OUTLINE_MAX_ACCURACY_M
import io.github.chamukalabs.ekigere.core.OutlineMethod
import io.github.chamukalabs.ekigere.data.Store
import io.github.chamukalabs.ekigere.record.Fix
import io.github.chamukalabs.ekigere.record.RecordingService
import io.github.chamukalabs.ekigere.ui.Confirm
import io.github.chamukalabs.ekigere.ui.Fact
import io.github.chamukalabs.ekigere.ui.Icons
import io.github.chamukalabs.ekigere.ui.ListRow
import io.github.chamukalabs.ekigere.ui.MainButton
import io.github.chamukalabs.ekigere.ui.PlainButton
import io.github.chamukalabs.ekigere.ui.Sheet
import io.github.chamukalabs.ekigere.ui.Space
import io.github.chamukalabs.ekigere.ui.Type
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

private val CORNER_BUTTON = 96.dp
private const val GPS_TICK_MS = 1_000L
private const val MIN_AREA_POINTS = 3

/**
 * Walk, draw or redraw an area outline. [redrawAreaId] adds a new version to that area.
 * [onDone] is called when the tools close, with the area id when an outline was saved.
 */
@Composable
fun AreaTools(app: EkigereApp, controller: MapController, redrawAreaId: String? = null, onDone: (String?) -> Unit = {}) {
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
    val current = draft
    val pending = saved
    val named = describing
    when {
        named != null -> {
            BackHandler { onDone(named) }
            DescribePage(app, named, onBack = null, onClose = null) { onDone(named) }
        }
        current != null -> DraftPanel(app, controller, current, unsaved, { draft }, update) { closed ->
            update(null)
            describing = closed
        }
        pending != null -> ContinueChoice(
            onContinue = { if (pending.method == OutlineMethod.WALKED) keepRecording(app); saved = null; update(pending) },
            onDiscard = { file.clear(); saved = null },
            onClose = { onDone(null) },
        )
        else -> StartChoice(
            onWalk = { keepRecording(app); update(AreaDraft(redrawAreaId ?: Store.newId(), OutlineMethod.WALKED, redrawAreaId != null)) },
            onDraw = { update(AreaDraft(redrawAreaId ?: Store.newId(), OutlineMethod.DRAWN, redrawAreaId != null)) },
            onClose = { onDone(null) },
        )
    }
}

@Composable
private fun ContinueChoice(onContinue: () -> Unit, onDiscard: () -> Unit, onClose: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    Sheet("Unfinished outline", onClose) {
        Text("An outline you started earlier was kept.", style = Type.BODY)
        MainButton("Continue it", onContinue, Modifier.fillMaxWidth())
        PlainButton("Throw it away", { confirm = true }, Modifier.fillMaxWidth())
    }
    if (confirm) Confirm("Throw away the unfinished outline?", "Throw away", onYes = onDiscard) { confirm = false }
}

@Composable
private fun StartChoice(onWalk: () -> Unit, onDraw: () -> Unit, onClose: () -> Unit) {
    Sheet("New outline", onClose) {
        ListRow("Walk it", "Go around the edge with the tablet. Most accurate.", onWalk, icon = Icons.START)
        ListRow("Draw it on the map", "Tap each corner. Good for a first idea.", onDraw, icon = Icons.EDIT)
    }
}

/** [onClosed] gets the area id once the outline is in the store. */
@Composable
private fun DraftPanel(
    app: EkigereApp, controller: MapController, draft: AreaDraft, unsaved: Boolean, live: () -> AreaDraft?, update: (AreaDraft?) -> Unit, onClosed: (String) -> Unit,
) {
    var message by remember { mutableStateOf<String?>(null) }
    var warning by remember { mutableStateOf<Closing.Ready?>(null) }
    var cancel by remember { mutableStateOf(false) }
    val latest by rememberUpdatedState(draft)
    val walked = draft.method == OutlineMethod.WALKED
    BackHandler { cancel = true }
    val finish = {
        when (val result = draft.close()) {
            is Closing.Rejected -> message = result.message
            is Closing.Ready -> if (result.warning != null) warning = result else onClosed(record(app, draft, result))
        }
    }
    Sheet(if (walked) "Walking the outline" else "Drawing the outline", onClose = null, footer = {
        MainButton("Finish outline", finish, Modifier.fillMaxWidth(), Icons.CHECK)
        Row(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
            PlainButton(if (walked) "Undo point" else "Undo corner", { update(draft.undo()) }, Modifier.weight(1f))
            PlainButton("Cancel", { cancel = true }, Modifier.weight(1f))
        }
    }) {
        if (unsaved) Text("Storage is full. This outline is not being saved.", style = Type.SECTION)
        Row(horizontalArrangement = Arrangement.spacedBy(Space.XL)) {
            Fact("${draft.lengthM.toInt()} m", "long")
            Fact("${draft.points.count { it.corner }}", "corners")
            if (walked) Fact("${draft.points.size}", "points")
        }
        if (draft.points.size >= MIN_AREA_POINTS) Text("About ${sizeText(draft.areaM2)} so far.", style = Type.BODY)
        if (walked) WalkInput(app, live, update) { message = it }
        else DrawInput(controller) { at -> update(latest.withDrawnCorner(at)) }
        message?.let { Text(it, style = Type.STRONG) }
    }
    warning?.let { ready ->
        Confirm(ready.warning!!, "Finish anyway", onYes = { onClosed(record(app, draft, ready)) }) { warning = null }
    }
    if (cancel) Confirm("Throw away this outline?", "Throw away", onYes = { update(null); controller.tapHandler = null }, no = "Keep it") { cancel = false }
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
    Text(if (paused) "Paused. Points are not being added." else remember(fix, tick) { gpsLine(app) }, style = Type.BODY)
    val corner = {
        val here = app.locator.freshPosition()
        val next = here?.let { live()?.withCorner(it) }
        if (next == null) say("No corner added. The GPS must be within ${OUTLINE_MAX_ACCURACY_M.toInt()} m. Wait a moment.")
        else { update(next); say("Corner added.") }
    }
    MainButton("Add corner here", corner, Modifier.fillMaxWidth().heightIn(min = CORNER_BUTTON), Icons.PIN)
    PlainButton(if (paused) "Resume adding points" else "Pause adding points", { paused = !paused }, Modifier.fillMaxWidth())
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
    Text("Tap the map at each corner.", style = Type.BODY)
}

private const val SMALL_AREA_M2 = 1_000.0

/** A building or a yard in square metres, a field in acres and hectares. */
internal fun sizeText(m2: Double) = if (m2 < SMALL_AREA_M2) "${m2.roundToInt()} m²" else "${acres(m2)} acres (${hectares(m2)} ha)"

internal fun acres(areaM2: Double) = "%.1f".format(Locale.US, areaM2 / Geo.SQUARE_METRES_PER_ACRE)

private fun record(app: EkigereApp, draft: AreaDraft, ready: Closing.Ready): String {
    val accuracy = if (draft.method == OutlineMethod.WALKED) ready.accuracyM else null
    app.store.record(Event.AreaOutlined(draft.areaId, draft.method, ready.outline, accuracy))
    return draft.areaId
}
