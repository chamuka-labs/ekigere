package io.github.chamukalabs.ekigere.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.chamukalabs.ekigere.EkigereApp
import io.github.chamukalabs.ekigere.core.Closing
import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.Geo
import io.github.chamukalabs.ekigere.core.LandState
import io.github.chamukalabs.ekigere.core.SIDES
import io.github.chamukalabs.ekigere.core.WalkLoop
import io.github.chamukalabs.ekigere.core.reviewOf
import io.github.chamukalabs.ekigere.data.Store
import io.github.chamukalabs.ekigere.ui.map.sizeText
import io.github.chamukalabs.ekigere.ui.review.shortTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class Page { LIST, WALKS, NEW_SET }

/** Every area and 3D photo set, and the ways to start one. */
@Composable
fun PlacesPanel(app: EkigereApp, onNewOutline: () -> Unit, onArea: (String) -> Unit, onSet: (String) -> Unit, onClose: () -> Unit) {
    val state by app.store.state.collectAsStateWithLifecycle()
    var page by remember { mutableStateOf(Page.LIST) }
    val back = { page = Page.LIST }
    when (page) {
        Page.LIST -> PlacesList(state, onNewOutline, { page = it }, onArea, onSet, onClose)
        Page.WALKS -> WalkPicker(app, state, onArea, back, onClose)
        Page.NEW_SET -> NewSet(app, null, onSet, back, onClose)
    }
}

@Composable
private fun PlacesList(
    state: LandState, onNewOutline: () -> Unit, go: (Page) -> Unit, onArea: (String) -> Unit, onSet: (String) -> Unit, onClose: () -> Unit,
) {
    Sheet("Areas", onClose, footer = { MainButton("New outline", onNewOutline, Modifier.fillMaxWidth(), Icons.AREA) }) {
        if (state.areas.isEmpty()) Text("No areas yet. Walk around a place, draw it on the map, or use a walk you already made.", style = Type.BODY)
        state.areas.values.forEach { area -> ListRow(area.name, sizeText(area.current.areaM2), { onArea(area.id) }, icon = Icons.AREA) }
        if (state.photoSets.isNotEmpty()) Section("3D photo sets")
        state.photoSets.values.forEach { set ->
            val review = state.reviewOf(set.id)
            ListRow(set.subject, "${count(review.photos, "photo")}, ${review.sides} of $SIDES directions", { onSet(set.id) }, icon = Icons.CUBE)
        }
        Section("Other ways to start")
        ListRow("Use a walk already made", "Turn a finished loop into an area", { go(Page.WALKS) }, icon = Icons.START)
        ListRow("3D photos of one thing", "A building, a trough, a tree", { go(Page.NEW_SET) }, icon = Icons.CUBE)
    }
}

/** What one recorded walk would become. */
private class WalkChoice(val walkId: String, val started: String, val label: String, val closing: Closing)

@Composable
private fun WalkPicker(app: EkigereApp, state: LandState, onArea: (String) -> Unit, onBack: () -> Unit, onClose: () -> Unit) {
    val used = state.areas.values.flatMap { a -> a.versions.mapNotNull { it.fromWalkId } }.toSet()
    val choices by produceState<List<WalkChoice>?>(null) {
        value = withContext(Dispatchers.IO) { state.walks.values.filter { it.endedMs != null }.map { choiceOf(app, it.id, it.startedMs) }.reversed() }
    }
    var asking by remember { mutableStateOf<WalkChoice?>(null) }
    val save: (WalkChoice) -> Unit = { choice ->
        val id = Store.newId()
        app.store.record(WalkLoop.event(id, choice.walkId, choice.closing as Closing.Ready))
        onArea(id)
    }
    Sheet("Use a walk", onClose, "Which one went around the area?", onBack) {
        if (choices == null) Text("Reading your walks.", style = Type.BODY)
        if (choices?.isEmpty() == true) Text("No finished walks yet.", style = Type.BODY)
        choices.orEmpty().forEach { choice ->
            val already = if (choice.walkId in used) ". Already used." else ""
            when (val closing = choice.closing) {
                is Closing.Ready -> ListRow(choice.started, choice.label + already, { if (closing.warning == null) save(choice) else asking = choice })
                is Closing.Rejected -> Column(Modifier.padding(Space.S)) {
                    Text(choice.started, style = Type.STRONG.copy(color = LandColors.MUTED))
                    Text("${choice.label}. ${closing.message}", style = Type.DETAIL)
                }
            }
        }
    }
    asking?.let { choice ->
        Confirm((choice.closing as Closing.Ready).warning!!, "Use it anyway", onYes = { save(choice) }) { asking = null }
    }
}

private fun choiceOf(app: EkigereApp, walkId: String, startedMs: Long): WalkChoice {
    val track = app.store.track(walkId)
    val closing = WalkLoop.close("", track)
    val area = (closing as? Closing.Ready)?.takeIf { it.warning == null }?.let { ", around ${sizeText(Geo.areaM2(it.outline))}" }.orEmpty()
    return WalkChoice(walkId, shortTime(startedMs), "${WalkLoop.draftOf("", track).lengthM.toInt()} m$area", closing)
}

@Composable
fun NewSet(app: EkigereApp, areaId: String?, onSet: (String) -> Unit, onBack: () -> Unit, onClose: () -> Unit) {
    var subject by remember { mutableStateOf("") }
    val start = {
        val id = Store.newId()
        app.store.record(Event.PhotoSetStarted(id, subject.trim(), areaId))
        onSet(id)
    }
    Sheet("New 3D photos", onClose, onBack = onBack, footer = { MainButton("Start", start, Modifier.fillMaxWidth(), Icons.CAMERA, enabled = subject.isNotBlank()) }) {
        Field(subject, { subject = it }, "What is it?")
        Text("1. Walk around it in small side steps, always facing it.", style = Type.BODY)
        Text("2. Each photo must show most of the one before.", style = Type.BODY)
        Text("3. Measure it with a tape when you are done.", style = Type.BODY)
    }
}

/** One 3D set: how good it is, more photos, and its measurements. */
@Composable
fun SetPanel(app: EkigereApp, setId: String, onPhotos: () -> Unit, onBack: () -> Unit, onClose: () -> Unit) {
    val state by app.store.state.collectAsStateWithLifecycle()
    val set = state.photoSets[setId] ?: return
    val review = state.reviewOf(setId)
    val photos = @Composable { MainButton(if (review.photos == 0) "Take photos" else "Take more photos", onPhotos, Modifier.fillMaxWidth(), Icons.CAMERA) }
    Sheet(set.subject, onClose, "3D photo set", onBack, footer = { photos() }) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.XL)) {
            Fact("${review.photos}", "photos")
            Fact("${review.sides} of $SIDES", "directions")
            if (review.weakLinks > 0) Fact("${review.weakLinks}", "weak joins")
        }
        if (review.weakLinks > 0) Text("A weak join may not connect to the photo before it. Take a few more there.", style = Type.BODY)
        Measurements(app, state.measurements.values.filter { it.photoSetId == setId }, photoSetId = setId)
    }
}
