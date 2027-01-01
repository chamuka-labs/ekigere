package io.github.chamukalabs.ekigere.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
import io.github.chamukalabs.ekigere.ui.capture.BODY
import io.github.chamukalabs.ekigere.ui.capture.BigButton
import io.github.chamukalabs.ekigere.ui.capture.QuietButton
import io.github.chamukalabs.ekigere.ui.capture.TITLE
import io.github.chamukalabs.ekigere.ui.map.Confirm
import io.github.chamukalabs.ekigere.ui.map.acres
import io.github.chamukalabs.ekigere.ui.map.hectares
import io.github.chamukalabs.ekigere.ui.review.shortTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val GAP = 12.dp

private enum class Page { LIST, WALKS, NEW_SET }

/** Every area and 3D photo set, and the ways to start one. */
@Composable
fun PlacesPanel(app: EkigereApp, onNewOutline: () -> Unit, onArea: (String) -> Unit, onSet: (String) -> Unit, onClose: () -> Unit) {
    val state by app.store.state.collectAsStateWithLifecycle()
    var page by remember { mutableStateOf(Page.LIST) }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(GAP)) {
        when (page) {
            Page.LIST -> PlacesList(state, onNewOutline, { page = it }, onArea, onSet, onClose)
            Page.WALKS -> WalkPicker(app, state, onArea) { page = Page.LIST }
            Page.NEW_SET -> NewSet(app, null, onSet) { page = Page.LIST }
        }
    }
}

@Composable
private fun PlacesList(
    state: LandState, onNewOutline: () -> Unit, go: (Page) -> Unit, onArea: (String) -> Unit, onSet: (String) -> Unit, onClose: () -> Unit,
) {
    val wide = Modifier.fillMaxWidth()
    BigButton("New outline", onNewOutline, wide)
    QuietButton("Use a walk already made", { go(Page.WALKS) }, wide)
    QuietButton("3D photos of one thing", { go(Page.NEW_SET) }, wide)
    if (state.areas.isNotEmpty()) Text("Areas", fontSize = TITLE, fontWeight = FontWeight.Bold)
    state.areas.values.forEach { area -> QuietButton("${area.name}, ${size(area.current.areaM2)}", { onArea(area.id) }, wide) }
    if (state.photoSets.isNotEmpty()) Text("3D photo sets", fontSize = TITLE, fontWeight = FontWeight.Bold)
    state.photoSets.values.forEach { set ->
        val review = state.reviewOf(set.id)
        QuietButton("${set.subject}, ${review.photos} photos, ${review.sides} of $SIDES directions", { onSet(set.id) }, wide)
    }
    QuietButton("Close", onClose, wide)
}

private fun size(m2: Double) = "${acres(m2)} acres (${hectares(m2)} ha)"

/** What one recorded walk would become. [closing] is null for a walk that has no usable points. */
private class WalkChoice(val walkId: String, val label: String, val closing: Closing)

@Composable
private fun WalkPicker(app: EkigereApp, state: LandState, onArea: (String) -> Unit, onBack: () -> Unit) {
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
    Text("Which walk went around the area?", fontSize = TITLE, fontWeight = FontWeight.Bold)
    if (choices?.isEmpty() == true) Text("No finished walks yet.", fontSize = BODY)
    choices.orEmpty().forEach { choice ->
        val already = if (choice.walkId in used) " Already used." else ""
        Text(choice.label + already, fontSize = BODY)
        when (val closing = choice.closing) {
            is Closing.Rejected -> Text(closing.message, fontSize = BODY, color = LandColors.MUTED)
            is Closing.Ready -> QuietButton("Use this walk", { if (closing.warning == null) save(choice) else asking = choice }, Modifier.fillMaxWidth())
        }
    }
    QuietButton("Back", onBack)
    asking?.let { choice ->
        Confirm((choice.closing as Closing.Ready).warning!!, "Close anyway", onYes = { save(choice) }) { asking = null }
    }
}

private fun choiceOf(app: EkigereApp, walkId: String, startedMs: Long): WalkChoice {
    val track = app.store.track(walkId)
    val closing = WalkLoop.close("", track)
    val area = (closing as? Closing.Ready)?.takeIf { it.warning == null }?.let { ", around ${size(Geo.areaM2(it.outline))}" }.orEmpty()
    return WalkChoice(walkId, "${shortTime(startedMs)}, ${WalkLoop.draftOf("", track).lengthM.toInt()} m$area.", closing)
}

@Composable
fun NewSet(app: EkigereApp, areaId: String?, onSet: (String) -> Unit, onBack: () -> Unit) {
    var subject by remember { mutableStateOf("") }
    Text("3D photos", fontSize = TITLE, fontWeight = FontWeight.Bold)
    Text("Walk around the thing in small side steps, always facing it. Each photo must show most of the one before. Then measure it with a tape.", fontSize = BODY)
    OutlinedTextField(subject, { subject = it }, Modifier.fillMaxWidth(), textStyle = TextStyle(fontSize = BODY), label = { Text("What is it?") }, singleLine = true)
    BigButton("Start", {
        val id = Store.newId()
        app.store.record(Event.PhotoSetStarted(id, subject.trim(), areaId))
        onSet(id)
    }, Modifier.fillMaxWidth(), enabled = subject.isNotBlank())
    QuietButton("Back", onBack)
}

/** One 3D set: how good it is, more photos, and its measurements. */
@Composable
fun SetPanel(app: EkigereApp, setId: String, onPhotos: () -> Unit, onClose: () -> Unit) {
    val state by app.store.state.collectAsStateWithLifecycle()
    val set = state.photoSets[setId] ?: return
    val review = state.reviewOf(setId)
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(GAP)) {
        Text(set.subject, fontSize = TITLE, fontWeight = FontWeight.Bold)
        Text("${review.photos} photos, facing ${review.sides} of $SIDES directions.", fontSize = BODY)
        if (review.weakLinks > 0) Text("${review.weakLinks} photos may not join the one before. Take a few more there.", fontSize = BODY)
        BigButton(if (review.photos == 0) "Take photos" else "Take more photos", onPhotos, Modifier.fillMaxWidth())
        Measurements(app, state.measurements.values.filter { it.photoSetId == setId }, photoSetId = setId)
        QuietButton("Close", onClose)
    }
}
