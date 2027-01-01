package io.github.chamukalabs.ekigere.ui.map

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.chamukalabs.ekigere.EkigereApp
import io.github.chamukalabs.ekigere.core.Area
import io.github.chamukalabs.ekigere.core.AreaStatus
import io.github.chamukalabs.ekigere.core.Checklist
import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.LandState
import io.github.chamukalabs.ekigere.core.ObservationKind
import io.github.chamukalabs.ekigere.core.OutlineVersion
import io.github.chamukalabs.ekigere.core.ProjectKind
import io.github.chamukalabs.ekigere.core.Zone
import io.github.chamukalabs.ekigere.core.measurementsOf
import io.github.chamukalabs.ekigere.core.observationsIn
import io.github.chamukalabs.ekigere.ui.LandColors
import io.github.chamukalabs.ekigere.ui.Measurements
import io.github.chamukalabs.ekigere.ui.NewSet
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
    onPhotoSet: (String) -> Unit,
    onClose: () -> Unit,
    controller: MapController? = null,
    modifier: Modifier = Modifier,
) {
    val state by app.store.state.collectAsStateWithLifecycle()
    val area = state.areas[areaId]
    var shown by remember(areaId) { mutableStateOf<Int?>(null) }
    var startingSet by remember(areaId) { mutableStateOf(false) }
    DisposableEffect(controller, areaId) { onDispose { controller?.ghost = null } }
    Surface(modifier, color = LandColors.PAPER, contentColor = LandColors.INK) {
        Column(Modifier.padding(SHEET_PAD).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(SHEET_GAP)) {
            if (area == null) {
                Text("This area is not in the records.", fontSize = TEXT_SIZE)
                ToolButton("Close", onClick = onClose)
                return@Column
            }
            if (startingSet) {
                NewSet(app, areaId, onPhotoSet) { startingSet = false }
                return@Column
            }
            DescribeForm(app, areaId, onSaved = {})
            AreaRecords(app, state, area)
            Measurements(app, state.measurementsOf(areaId), areaId = areaId)
            ToolButton("3D photos of this area") { startingSet = true }
            state.photoSets.values.filter { it.areaId == areaId }.forEach { set -> ToolButton("3D set: ${set.subject}") { onPhotoSet(set.id) } }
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

/** What was recorded here, and what is still missing for this kind of project. */
@Composable
private fun AreaRecords(app: EkigereApp, state: LandState, area: Area) {
    val here = state.observationsIn(area.id)
    val photos = here.count { it.kind == ObservationKind.PHOTO }
    val notes = here.count { it.kind == ObservationKind.VOICE }
    val markers = here.count { it.kind == ObservationKind.MARKER }
    Text("Recorded here: $photos photos, $notes voice notes, $markers markers.", fontSize = TEXT_SIZE)
    Text("Checklist", fontSize = TEXT_SIZE, fontWeight = FontWeight.Bold)
    Checklist.of(area.project).forEach { item ->
        val done = Checklist.done(item, state, area)
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = TOUCH_MIN)) {
            // Items found in the records tick themselves, so they cannot be ticked by hand.
            Checkbox(done, item.found?.let { null } ?: { app.store.record(Event.Checked(area.id, item.key, it)) })
            Text(item.label, fontSize = TEXT_SIZE)
        }
    }
}

@Composable
private fun VersionRow(v: OutlineVersion, isCurrent: Boolean, isShown: Boolean, onTap: () -> Unit) {
    val accuracy = v.accuracyM?.let { ", GPS within %.0f m".format(Locale.US, it) }.orEmpty()
    val label = "Version ${v.version}${if (isCurrent) " (current)" else ""}: ${WHEN.withZone(Zone.current).format(Instant.ofEpochMilli(v.atMs))}, " +
        "${v.method.label.lowercase()}${if (v.fromWalkId == null) "" else " (from a recorded walk)"}, about ${acres(v.areaM2)} acres (${hectares(v.areaM2)} ha)$accuracy"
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
    val area: Area? = remember(areaId) { app.store.state.value.areas[areaId] }
    var name by remember(areaId) { mutableStateOf(area?.name.orEmpty()) }
    var status by remember(areaId) { mutableStateOf(area?.status ?: AreaStatus.IDEA) }
    var note by remember(areaId) { mutableStateOf(area?.note.orEmpty()) }
    var project by remember(areaId) { mutableStateOf(area?.project) }
    val textStyle = TextStyle(fontSize = TEXT_SIZE)
    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), textStyle = textStyle, label = { Text("Name") }, singleLine = true)
    Row(horizontalArrangement = Arrangement.spacedBy(SHEET_GAP)) {
        AreaStatus.entries.forEach { s -> MapButton(s.label, filled = s == status) { status = s } }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(SHEET_GAP)) {
        ProjectKind.entries.forEach { k -> MapButton(k.label, filled = k == project) { project = k } }
    }
    OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), textStyle = textStyle, label = { Text("Note") })
    BigButton("Save") {
        app.store.record(Event.AreaDescribed(areaId, name.trim().ifBlank { area?.name ?: "Area" }, status, note.trim(), project))
        onSaved()
    }
}
