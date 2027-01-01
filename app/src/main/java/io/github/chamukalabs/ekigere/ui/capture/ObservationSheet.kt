package io.github.chamukalabs.ekigere.ui.capture

import android.graphics.Bitmap
import android.media.MediaPlayer
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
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
import io.github.chamukalabs.ekigere.ui.LandColors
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
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("This observation was removed.", fontSize = BODY)
            BigButton("Close", onClose)
        }
        return
    }
    val file = observation.file?.let(app.store::mediaFile)
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(title(observation), fontSize = TITLE, fontWeight = FontWeight.Bold)
        when (observation.kind) {
            ObservationKind.PHOTO -> file?.let { Photo(it) }
            ObservationKind.VOICE -> file?.let { Playback(it) }
            ObservationKind.MARKER -> Unit
        }
        Text(positionText(observation.position), fontSize = BODY)
        Text(localTime(observation.atMs), fontSize = BODY)
        if (observation.kind != ObservationKind.MARKER) Text(headingText(observation.headingDeg) + observation.headingQuality?.takeIf { it != HeadingQuality.STEADY }?.let { ", ${it.label}" }.orEmpty(), fontSize = BODY)
        AreaOf(app, state, observation)
        NoteEditor(app, observation)
        TagChips(app, observation)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BigButton("Close", onClose)
            RemoveButton(app, observation.id, onClose)
        }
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
    Text(link?.let { "Belongs to ${it.area.name}: ${it.reason.label}." } ?: "Belongs to no area.", fontSize = BODY)
    if (!choosing) {
        QuietButton("Change area", { choosing = true })
        return
    }
    val choose: (String?) -> Unit = {
        app.store.record(Event.AreaChosen(observation.id, it))
        choosing = false
    }
    state.areas.values.forEach { area -> Choice(area.name, area.id == link?.area?.id) { choose(area.id) } }
    Choice("No area", link == null) { choose(null) }
}

@Composable
private fun Photo(file: File) {
    val bitmap by produceState<Bitmap?>(null, file) {
        value = withContext(Dispatchers.IO) { decodeUpright(file, PHOTO_PX) }
    }
    val image = bitmap
    if (image == null) {
        Text(if (file.exists()) "Loading photo" else "The photo file is missing.", fontSize = BODY)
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
        Text(it, fontSize = BODY)
        return
    }
    BigButton(if (playing) "Pause" else "Play ${clock(durationMs)}", {
        if (playing) player.pause() else player.start()
        playing = !playing
    })
}

@Composable
private fun NoteEditor(app: EkigereApp, observation: Observation) {
    var draft by remember(observation.id) { mutableStateOf(observation.note) }
    OutlinedTextField(
        value = draft,
        onValueChange = { draft = it },
        label = { Text("Note", fontSize = BODY) },
        textStyle = TextStyle(fontSize = BODY),
        modifier = Modifier.fillMaxWidth(),
    )
    DisposableEffect(observation.id) {
        onDispose {
            val stored = app.store.state.value.observations[observation.id]
            if (stored != null && draft != stored.note) app.store.record(Event.Annotated(observation.id, draft, stored.tags))
        }
    }
    if (draft != observation.note) {
        BigButton("Save note", { app.store.record(Event.Annotated(observation.id, draft, observation.tags)) })
    }
}

@Composable
private fun RemoveButton(app: EkigereApp, id: String, onClose: () -> Unit) {
    var confirming by remember { mutableStateOf(false) }
    if (!confirming) {
        QuietButton("Remove", { confirming = true })
        return
    }
    BigButton("Yes, remove it", {
        app.store.record(Event.ObservationRemoved(id))
        onClose()
    }, container = LandColors.INK)
    QuietButton("Keep it", { confirming = false })
}
