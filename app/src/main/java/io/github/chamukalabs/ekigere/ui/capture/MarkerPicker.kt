package io.github.chamukalabs.ekigere.ui.capture

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.chamukalabs.ekigere.EkigereApp
import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.MarkerType
import io.github.chamukalabs.ekigere.core.ObservationKind
import io.github.chamukalabs.ekigere.core.Position
import io.github.chamukalabs.ekigere.data.Store
import io.github.chamukalabs.ekigere.record.FRESH_FIX_MS
import io.github.chamukalabs.ekigere.ui.LandColors
import kotlinx.coroutines.delay

private const val AVERAGE_MS = 30_000L
private const val PROGRESS_TICK_MS = 250L
private val TYPE_BUTTON_WIDTH = 220.dp
const val WAIT_FOR_GPS = "No GPS fix yet. Wait for GPS, then try again. Nothing was saved."

/** Saves a named point marker at the current fix, or at a 30 second average of fixes. */
@OptIn(ExperimentalLayoutApi::class)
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

    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(chosen?.label ?: "Add a marker", fontSize = TITLE, fontWeight = FontWeight.Bold)
        if (chosen == null) {
            TypeButtons { type = it; message = null }
            QuietButton("Cancel", onDone)
            return@Column
        }
        if (chosen == MarkerType.CORNER) {
            QuietButton(if (newArea) "Same area as last corner" else "New area", { newArea = !newArea })
        }
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("Name, or leave empty for $defaultName", fontSize = BODY) },
            textStyle = TextStyle(fontSize = BODY),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        message?.let { Text(it, fontSize = BODY, fontWeight = FontWeight.Bold) }
        if (averaging) {
            Averaging(app, onResult = { averaging = false; save(it) }, onCancel = { averaging = false })
            return@Column
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BigButton("Save $finalName here", { save(app.locator.freshPosition()) }, container = if (chosen == MarkerType.AVOID) LandColors.AVOID else null)
            QuietButton("Average for 30 seconds", {
                message = null
                averaging = true
            })
            QuietButton("Back", { type = null })
        }
    }
}

@Composable
private fun TypeButtons(onPick: (MarkerType) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        MarkerType.entries.forEach { type ->
            val container = if (type == MarkerType.AVOID) LandColors.AVOID else LandColors.INK
            BigButton(type.label, { onPick(type) }, Modifier.widthIn(min = TYPE_BUTTON_WIDTH), container = container)
        }
    }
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
    Text("Averaging. ${fixes.size} fixes so far. Hold still.", fontSize = BODY)
    LinearProgressIndicator(progress = { elapsed.toFloat() / AVERAGE_MS }, modifier = Modifier.fillMaxWidth())
    QuietButton("Cancel averaging", onCancel)
}
