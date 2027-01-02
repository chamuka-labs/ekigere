package io.github.chamukalabs.ekigere.ui.map

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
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
import io.github.chamukalabs.ekigere.ui.Choices
import io.github.chamukalabs.ekigere.ui.Fact
import io.github.chamukalabs.ekigere.ui.Field
import io.github.chamukalabs.ekigere.ui.Icons
import io.github.chamukalabs.ekigere.ui.ListRow
import io.github.chamukalabs.ekigere.ui.MainButton
import io.github.chamukalabs.ekigere.ui.Measurements
import io.github.chamukalabs.ekigere.ui.NewSet
import io.github.chamukalabs.ekigere.ui.PlainButton
import io.github.chamukalabs.ekigere.ui.Section
import io.github.chamukalabs.ekigere.ui.Sheet
import io.github.chamukalabs.ekigere.ui.Space
import io.github.chamukalabs.ekigere.ui.TOUCH_STILL
import io.github.chamukalabs.ekigere.ui.Type
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

private val WHEN = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.UK)

private enum class AreaPage { SUMMARY, EDIT, NEW_SET }

/** One area: what it is, what was recorded there and what is missing. Changing its name, status or note is a page of its own. */
@Composable
fun AreaSheet(
    app: EkigereApp,
    areaId: String,
    onRedraw: () -> Unit,
    onPhotoSet: (String) -> Unit,
    onBack: () -> Unit,
    onClose: () -> Unit,
    controller: MapController,
) {
    val state by app.store.state.collectAsStateWithLifecycle()
    val area = state.areas[areaId]
    var page by remember(areaId) { mutableStateOf(AreaPage.SUMMARY) }
    val summary = { page = AreaPage.SUMMARY }
    DisposableEffect(controller, areaId) { onDispose { controller.ghost = null } }
    when {
        area == null -> Sheet("Area", onClose, onBack = onBack) { Text("This area is not in the records.", style = Type.BODY) }
        page == AreaPage.NEW_SET -> NewSet(app, areaId, onPhotoSet, summary, onClose)
        page == AreaPage.EDIT -> DescribePage(app, areaId, onBack = summary, onClose = onClose, onSaved = summary)
        else -> AreaSummary(app, state, area, controller, { page = it }, onRedraw, onPhotoSet, onBack, onClose)
    }
}

@Composable
private fun AreaSummary(
    app: EkigereApp, state: LandState, area: Area, controller: MapController, go: (AreaPage) -> Unit,
    onRedraw: () -> Unit, onPhotoSet: (String) -> Unit, onBack: () -> Unit, onClose: () -> Unit,
) {
    val about = listOfNotNull(sizeText(area.current.areaM2), area.status.label, area.project?.label)
    Sheet(area.name, onClose, about.joinToString(", "), onBack) {
        val here = state.observationsIn(area.id)
        Row(horizontalArrangement = Arrangement.spacedBy(Space.XL)) {
            Fact("${here.count { it.kind == ObservationKind.PHOTO }}", "photos")
            Fact("${here.count { it.kind == ObservationKind.VOICE }}", "voice notes")
            Fact("${here.count { it.kind == ObservationKind.MARKER }}", "markers")
        }
        if (area.note.isNotBlank()) Text(area.note, style = Type.BODY)
        PlainButton("Edit name and details", { go(AreaPage.EDIT) }, Modifier.fillMaxWidth(), Icons.EDIT)
        AreaChecklist(app, state, area)
        Measurements(app, state.measurementsOf(area.id), areaId = area.id)
        Section("3D photo sets")
        state.photoSets.values.filter { it.areaId == area.id }.forEach { set -> ListRow(set.subject, null, { onPhotoSet(set.id) }, icon = Icons.CUBE) }
        PlainButton("New 3D photos here", { go(AreaPage.NEW_SET) }, Modifier.fillMaxWidth(), Icons.CUBE)
        Outlines(area, controller)
        PlainButton("Redraw the outline", onRedraw, Modifier.fillMaxWidth(), Icons.AREA)
    }
}

/** What is still missing for this kind of project. */
@Composable
private fun AreaChecklist(app: EkigereApp, state: LandState, area: Area) {
    val items = Checklist.of(area.project).map { it to Checklist.done(it, state, area) }
    Section("Checklist", "${items.count { it.second }} of ${items.size}")
    if (area.project == null) Text("Choose a kind of project under details to get its full list.", style = Type.DETAIL)
    items.forEach { (item, done) ->
        // Items found in the records tick themselves, so they cannot be ticked by hand.
        val byHand = item.found == null
        val tick: (Boolean) -> Unit = { app.store.record(Event.Checked(area.id, item.key, it)) }
        Row(
            Modifier.fillMaxWidth().heightIn(min = TOUCH_STILL).toggleable(done, enabled = byHand, role = Role.Checkbox, onValueChange = tick),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.M),
        ) {
            Checkbox(done, null, enabled = byHand)
            Text(item.label, style = Type.BODY)
        }
    }
}

/** Every outline this area has had. Pressing an old one shows it faintly on the map. */
@Composable
private fun Outlines(area: Area, controller: MapController) {
    var shown by remember(area.id) { mutableStateOf<Int?>(null) }
    Section("Outline", if (area.versions.size == 1) null else "${area.versions.size} versions")
    area.versions.reversed().forEach { v ->
        ListRow(versionTitle(v, v == area.current), versionDetail(v), {
            shown = if (shown == v.version) null else v.version
            controller.ghost = area.versions.firstOrNull { it.version == shown }?.outline
        }, trailing = null, on = shown == v.version)
    }
}

private fun versionTitle(v: OutlineVersion, current: Boolean) =
    "${v.method.label}${if (v.fromWalkId == null) "" else " (from a recorded walk)"}, ${WHEN.withZone(Zone.current).format(Instant.ofEpochMilli(v.atMs))}${if (current) ", current" else ""}"

private fun versionDetail(v: OutlineVersion): String {
    val accuracy = v.accuracyM?.let { ", GPS within %.0f m".format(Locale.US, it) }.orEmpty()
    return "Version ${v.version}, about ${sizeText(v.areaM2)}$accuracy"
}

/** Name, status, project and note. Leaving the page keeps what was typed; earlier descriptions stay in the history. */
@Composable
internal fun DescribePage(app: EkigereApp, areaId: String, onBack: (() -> Unit)?, onClose: (() -> Unit)?, onSaved: () -> Unit) {
    val area: Area? = remember(areaId) { app.store.state.value.areas[areaId] }
    var name by remember(areaId) { mutableStateOf(area?.name.orEmpty()) }
    var status by remember(areaId) { mutableStateOf(area?.status ?: AreaStatus.IDEA) }
    var note by remember(areaId) { mutableStateOf(area?.note.orEmpty()) }
    var project by remember(areaId) { mutableStateOf(area?.project) }
    val typed by rememberUpdatedState(Event.AreaDescribed(areaId, name.trim().ifBlank { area?.name ?: "Area" }, status, note.trim(), project))
    DisposableEffect(areaId) {
        onDispose {
            val stored = app.store.state.value.areas[areaId]
            if (stored != null && typed != Event.AreaDescribed(areaId, stored.name, stored.status, stored.note, stored.project)) app.store.record(typed)
        }
    }
    Sheet("Details", onClose, onBack = onBack, footer = { MainButton("Save", onSaved, Modifier.fillMaxWidth()) }) {
        Field(name, { name = it }, "Name")
        Section("Status")
        Choices(AreaStatus.entries, status, { it.label }) { status = it }
        Section("Kind of project")
        Choices(ProjectKind.entries, project, { it.label }) { project = it }
        Section("Note")
        Field(note, { note = it }, "Anything worth knowing", lines = true)
    }
}
