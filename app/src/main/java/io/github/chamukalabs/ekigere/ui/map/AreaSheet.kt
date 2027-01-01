package io.github.chamukalabs.ekigere.ui.map

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.chamukalabs.ekigere.EkigereApp
import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.OutlineVersion
import io.github.chamukalabs.ekigere.core.Area
import io.github.chamukalabs.ekigere.core.AreaStatus
import io.github.chamukalabs.ekigere.core.Zone
import io.github.chamukalabs.ekigere.ui.LandColors
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

private val WHEN = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.UK)
private val SHEET_PAD = 20.dp
private val SHEET_GAP = 12.dp

/**
 * One area: its name, status and note, its area and every outline version.
 * Tapping an old version shows it faintly on the map when [controller] is given.
 */
@Composable
fun AreaSheet(
    app: EkigereApp,
    areaId: String,
    onRedraw: () -> Unit,
    onClose: () -> Unit,
    controller: MapController? = null,
    modifier: Modifier = Modifier,
) {
    val state by app.store.state.collectAsStateWithLifecycle()
    val area = state.areas[areaId]
    var shown by remember(areaId) { mutableStateOf<Int?>(null) }
    DisposableEffect(controller, areaId) { onDispose { controller?.ghost = null } }
    Surface(modifier, color = LandColors.PAPER, contentColor = LandColors.INK) {
        Column(Modifier.padding(SHEET_PAD).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(SHEET_GAP)) {
            if (area == null) {
                Text("This area is not in the records.", fontSize = TEXT_SIZE)
                ToolButton("Close", onClick = onClose)
                return@Column
            }
            DescribeForm(app, areaId, onSaved = {})
            Text("Area about ${acres(area.current.areaM2)} acres (${hectares(area.current.areaM2)} ha).", fontSize = TEXT_SIZE)
            Text("Outline versions. Tap one to see it on the map.", fontSize = TEXT_SIZE, color = LandColors.MUTED)
            area.versions.reversed().forEach { v ->
                VersionRow(v, isCurrent = v == area.current, isShown = shown == v.version) {
                    shown = if (shown == v.version) null else v.version
                    controller?.ghost = area.versions.firstOrNull { it.version == shown }?.outline
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(SHEET_GAP)) {
                ToolButton("Redraw outline", onClick = onRedraw)
                ToolButton("Close", onClick = onClose)
            }
        }
    }
}

@Composable
private fun VersionRow(v: OutlineVersion, isCurrent: Boolean, isShown: Boolean, onTap: () -> Unit) {
    val accuracy = v.accuracyM?.let { ", GPS within %.0f m".format(Locale.US, it) }.orEmpty()
    val label = "Version ${v.version}${if (isCurrent) " (current)" else ""}: ${WHEN.withZone(Zone.current).format(Instant.ofEpochMilli(v.atMs))}, " +
        "${v.method.label.lowercase()}, about ${acres(v.areaM2)} acres (${hectares(v.areaM2)} ha)$accuracy"
    Surface(
        Modifier.fillMaxWidth().heightIn(min = TOUCH_MIN).clickable(onClick = onTap),
        color = if (isShown) LandColors.LINE else LandColors.PAPER,
        contentColor = LandColors.INK,
    ) {
        Text(label, fontSize = TEXT_SIZE, modifier = Modifier.padding(vertical = SHEET_GAP))
    }
}

/** Name, status and note. Saving records a AreaDescribed, so earlier descriptions stay in the history. */
@Composable
internal fun DescribeForm(app: EkigereApp, areaId: String, onSaved: () -> Unit) {
    val area: Area? = app.store.state.value.areas[areaId]
    var name by remember(areaId) { mutableStateOf(area?.name.orEmpty()) }
    var status by remember(areaId) { mutableStateOf(area?.status ?: AreaStatus.IDEA) }
    var note by remember(areaId) { mutableStateOf(area?.note.orEmpty()) }
    val textStyle = TextStyle(fontSize = TEXT_SIZE)
    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), textStyle = textStyle, label = { Text("Name") }, singleLine = true)
    Row(horizontalArrangement = Arrangement.spacedBy(SHEET_GAP)) {
        AreaStatus.entries.forEach { s -> MapButton(s.label, filled = s == status) { status = s } }
    }
    OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), textStyle = textStyle, label = { Text("Note") })
    BigButton("Save") {
        app.store.record(Event.AreaDescribed(areaId, name.trim().ifBlank { area?.name ?: "Area" }, status, note.trim()))
        onSaved()
    }
}
