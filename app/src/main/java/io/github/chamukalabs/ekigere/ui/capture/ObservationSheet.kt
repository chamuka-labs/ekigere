package io.github.chamukalabs.ekigere.ui.capture

import android.graphics.Bitmap
import android.media.MediaPlayer
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.chamukalabs.ekigere.EkigereApp
import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.HeadingQuality
import io.github.chamukalabs.ekigere.core.LandState
import io.github.chamukalabs.ekigere.core.MarkerType
import io.github.chamukalabs.ekigere.core.Observation
import io.github.chamukalabs.ekigere.core.ObservationKind
import io.github.chamukalabs.ekigere.core.areaOf
import io.github.chamukalabs.ekigere.ui.Choices
import io.github.chamukalabs.ekigere.ui.Confirm
import io.github.chamukalabs.ekigere.ui.Field
import io.github.chamukalabs.ekigere.ui.Icons
import io.github.chamukalabs.ekigere.ui.ListRow
import io.github.chamukalabs.ekigere.ui.MainButton
import io.github.chamukalabs.ekigere.ui.PlainButton
import io.github.chamukalabs.ekigere.ui.Section
import io.github.chamukalabs.ekigere.ui.Sheet
import io.github.chamukalabs.ekigere.ui.Space
import io.github.chamukalabs.ekigere.ui.Type
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val PHOTO_PX = 1600
private val PHOTO_MAX_HEIGHT = 520.dp

/** Details of one observation: the photo or voice note, where and when, and the note and tags to edit. */
@Composable
fun ObservationSheet(app: EkigereApp, observationId: String, onClose: () -> Unit) {
    val state by app.store.state.collectAsStateWithLifecycle()
    val observation = state.observations[observationId]
    if (observation == null) {
        Sheet("Removed", onClose) { Text("This observation was removed.", style = Type.BODY) }
        return
    }
    val file = observation.file?.let(app.store::mediaFile)
    Sheet(title(observation), onClose, localTime(observation.atMs)) {
        when (observation.kind) {
            ObservationKind.PHOTO -> file?.let { Photo(it) }
            ObservationKind.VOICE -> file?.let { Playback(it) }
            ObservationKind.MARKER -> Unit
        }
        Text(positionText(observation.position), style = Type.DETAIL)
        if (observation.kind != ObservationKind.MARKER) Text(headingText(observation.headingDeg) + observation.headingQuality?.takeIf { it != HeadingQuality.STEADY }?.let { ", ${it.label}" }.orEmpty(), style = Type.DETAIL)
        NoteEditor(app, observation)
        Section("What it shows")
        TagChips(app, observation)
        AreaOf(app, state, observation)
        RemoveButton(app, observation.id, onClose)
    }
}

private fun title(o: Observation): String = when (o.kind) {
    ObservationKind.PHOTO -> "Photo"
    ObservationKind.VOICE -> "Voice note"
    ObservationKind.MARKER -> listOfNotNull(o.marker?.label ?: MarkerType.OTHER.label, o.name).joinToString(" ")
}

/** The area it belongs to and why, with a way to correct it. */
@Composable
private fun AreaOf(app: EkigereApp, state: LandState, observation: Observation) {
    if (state.areas.isEmpty()) return
    var choosing by remember(observation.id) { mutableStateOf(false) }
    val link = state.areaOf(observation)
    Section("Area")
    if (!choosing) {
        ListRow(link?.area?.name ?: "No area", link?.reason?.label, { choosing = true }, icon = Icons.AREA, trailing = Icons.EDIT)
        return
    }
    val current = link?.area?.id
    Choices(state.areas.keys.toList() + null, current, { id -> id?.let { state.areas[it]?.name } ?: "No area" }) {
        app.store.record(Event.AreaChosen(observation.id, it))
        choosing = false
    }
}

@Composable
private fun Photo(file: File) {
    val bitmap by produceState<Bitmap?>(null, file) {
        value = withContext(Dispatchers.IO) { decodeUpright(file, PHOTO_PX) }
    }
    val image = bitmap
    if (image == null) {
        Text(if (file.exists()) "Loading photo" else "The photo file is missing.", style = Type.BODY)
        return
    }
    Image(
        image.asImageBitmap(),
        "Photo",
        Modifier.fillMaxWidth().heightIn(max = PHOTO_MAX_HEIGHT),
        contentScale = ContentScale.Fit,
    )
}

@Composable
private fun Playback(file: File) {
    var playing by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var durationMs by remember { mutableStateOf(0L) }
    val player = remember(file) { MediaPlayer() }
    DisposableEffect(player) {
        runCatching {
            player.setDataSource(file.path)
            player.prepare()
            durationMs = player.duration.toLong()
        }.onFailure { problem = "This voice note cannot be played." }
        player.setOnCompletionListener { playing = false }
        onDispose { player.release() }
    }
    problem?.let {
        Text(it, style = Type.BODY)
        return
    }
    MainButton(if (playing) "Pause" else "Play ${clock(durationMs)}", {
        if (playing) player.pause() else player.start()
        playing = !playing
    }, Modifier.fillMaxWidth(), if (playing) Icons.STOP else Icons.START)
}

@Composable
private fun NoteEditor(app: EkigereApp, observation: Observation) {
    var draft by remember(observation.id) { mutableStateOf(observation.note) }
    Field(draft, { draft = it }, "Note", lines = true)
    DisposableEffect(observation.id) {
        onDispose {
            val stored = app.store.state.value.observations[observation.id]
            if (stored != null && draft != stored.note) app.store.record(Event.Annotated(observation.id, draft, stored.tags))
        }
    }
    if (draft != observation.note) {
        MainButton("Save note", { app.store.record(Event.Annotated(observation.id, draft, observation.tags)) }, Modifier.fillMaxWidth())
    }
}

@Composable
private fun RemoveButton(app: EkigereApp, id: String, onClose: () -> Unit) {
    var confirming by remember { mutableStateOf(false) }
    PlainButton("Remove", { confirming = true }, Modifier.fillMaxWidth().padding(top = Space.M))
    if (confirming) Confirm("Remove this record from the map and the lists?", "Remove", {
        app.store.record(Event.ObservationRemoved(id))
        onClose()
    }, "Keep it") { confirming = false }
}
