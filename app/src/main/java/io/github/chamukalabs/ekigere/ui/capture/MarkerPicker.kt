package io.github.chamukalabs.ekigere.ui.capture

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.chamukalabs.ekigere.EkigereApp
import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.MarkerType
import io.github.chamukalabs.ekigere.core.ObservationKind
import io.github.chamukalabs.ekigere.core.Position
import io.github.chamukalabs.ekigere.data.Store
import io.github.chamukalabs.ekigere.record.FRESH_FIX_MS
import io.github.chamukalabs.ekigere.ui.Choices
import io.github.chamukalabs.ekigere.ui.Field
import io.github.chamukalabs.ekigere.ui.Icons
import io.github.chamukalabs.ekigere.ui.LandColors
import io.github.chamukalabs.ekigere.ui.MainButton
import io.github.chamukalabs.ekigere.ui.PlainButton
import io.github.chamukalabs.ekigere.ui.Sheet
import io.github.chamukalabs.ekigere.ui.Space
import io.github.chamukalabs.ekigere.ui.Type
import kotlinx.coroutines.delay

private const val AVERAGE_MS = 30_000L
private const val PROGRESS_TICK_MS = 250L
const val WAIT_FOR_GPS = "No GPS fix yet. Wait for GPS, then try again. Nothing was saved."

/** Saves a named point marker at the current fix, or at a 30 second average of fixes. */
@Composable
fun MarkerPicker(app: EkigereApp, onDone: () -> Unit) {
    val state by app.store.state.collectAsStateWithLifecycle()
    var type by remember { mutableStateOf<MarkerType?>(null) }
    var newArea by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var averaging by remember { mutableStateOf(false) }
    val names = state.observations.values.mapNotNull { it.name }
    val chosen = type
    val defaultName = chosen?.let { MarkerNames.next(it, names, newArea) }.orEmpty()
    val finalName = name.trim().ifEmpty { defaultName }

    fun save(position: Position?) {
        val kind = chosen ?: return
        if (position == null) {
            message = WAIT_FOR_GPS
            return
        }
        app.store.record(
            Event.Observed(
                id = Store.newId(),
                walkId = state.openWalk?.id,
                kind = ObservationKind.MARKER,
                position = position,
                marker = kind,
                name = finalName,
            ),
        )
        onDone()
    }

    if (chosen == null) {
        Sheet("Add a marker", onDone, "Where you stand now") { TypeTiles { type = it; message = null } }
        return
    }
    val wide = Modifier.fillMaxWidth()
    Sheet(chosen.label, onDone, onBack = { type = null; averaging = false }, footer = {
        if (!averaging) {
            MainButton("Save $finalName here", { save(app.locator.freshPosition()) }, wide, Icons.of(chosen), container = if (chosen == MarkerType.AVOID) LandColors.AVOID else LandColors.INK)
            PlainButton("Stand still 30 seconds for a better position", { message = null; averaging = true }, wide)
        }
    }) {
        if (averaging) {
            Averaging(app, onResult = { averaging = false; save(it) }, onCancel = { averaging = false })
            return@Sheet
        }
        Field(name, { name = it }, "Name, or leave empty for $defaultName")
        if (chosen == MarkerType.CORNER) Choices(listOf(false, true), newArea, { if (it) "New area" else "Same area as last corner" }) { newArea = it }
        message?.let { Text(it, style = Type.STRONG) }
    }
}

@Composable
private fun TypeTiles(onPick: (MarkerType) -> Unit) {
    MarkerType.entries.filter { it != MarkerType.AVOID }.chunked(2).forEach { pair ->
        Row(horizontalArrangement = Arrangement.spacedBy(Space.S)) {
            pair.forEach { type -> PlainButton(type.label, { onPick(type) }, Modifier.weight(1f), Icons.of(type)) }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
    MainButton(MarkerType.AVOID.label, { onPick(MarkerType.AVOID) }, Modifier.fillMaxWidth(), Icons.of(MarkerType.AVOID), container = LandColors.AVOID)
}

/** Collects every new fix for 30 seconds, then hands back the accuracy weighted mean, or null with no fix. */
@Composable
private fun Averaging(app: EkigereApp, onResult: (Position?) -> Unit, onCancel: () -> Unit) {
    val fixes = remember { mutableStateListOf<Position>() }
    var elapsed by remember { mutableStateOf(0L) }
    val finish by rememberUpdatedState(onResult)
    LaunchedEffect(Unit) {
        var lastSeen = app.locator.fix.value?.location?.elapsedRealtimeNanos
        while (elapsed < AVERAGE_MS) {
            delay(PROGRESS_TICK_MS)
            elapsed += PROGRESS_TICK_MS
            val fix = app.locator.fix.value?.takeIf { it.ageMs() <= FRESH_FIX_MS } ?: continue
            if (fix.location.elapsedRealtimeNanos == lastSeen) continue
            lastSeen = fix.location.elapsedRealtimeNanos
            fixes += fix.position()
        }
        finish(MarkerNames.average(fixes))
    }
    Text("Hold still. ${fixes.size} positions so far.", style = Type.BODY)
    LinearProgressIndicator(progress = { elapsed.toFloat() / AVERAGE_MS }, modifier = Modifier.fillMaxWidth(), color = LandColors.INK, trackColor = LandColors.LINE)
    PlainButton("Cancel", onCancel, Modifier.fillMaxWidth())
}
