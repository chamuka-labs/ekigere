package io.github.chamukalabs.ekigere.ui.review

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.chamukalabs.ekigere.EkigereApp
import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.LandState
import io.github.chamukalabs.ekigere.core.LandTag
import io.github.chamukalabs.ekigere.core.LatLon
import io.github.chamukalabs.ekigere.core.Observation
import io.github.chamukalabs.ekigere.core.ObservationKind
import io.github.chamukalabs.ekigere.core.Suggestion
import io.github.chamukalabs.ekigere.core.SuggestionSource
import io.github.chamukalabs.ekigere.core.Verdict
import io.github.chamukalabs.ekigere.ui.LandColors

const val TRIAL_NOTE = "Trial: accuracy not measured yet."
private const val PERCENT = 100
private val BIG_PHOTO = 360.dp
private val SMALL_PHOTO = 180.dp
private const val MAX_EVIDENCE_SHOWN = 6

private fun title(source: SuggestionSource) = when (source) {
    SuggestionSource.PHOTO_TAG -> "Suggested photo tag"
    SuggestionSource.TRANSCRIPT -> "Words heard in a voice note"
    SuggestionSource.FLAG -> "A place to check"
}

@Composable
fun SuggestionCard(app: EkigereApp, s: Suggestion, state: LandState, onShowOnMap: (LatLon) -> Unit) {
    var correcting by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().border(2.dp, LandColors.INK).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(title(s.source), style = HEADING)
        Text(s.text, style = BODY)
        if (s.source == SuggestionSource.PHOTO_TAG) Text(TRIAL_NOTE, style = BODY)
        val confidence = s.confidence?.let { " Confidence ${(it * PERCENT).toInt()} percent." }.orEmpty()
        Text("From ${s.model}.$confidence Suggested ${shortTime(s.atMs)}.", style = SMALL)
        Evidence(app, s, state)
        s.at?.let { at -> PlainButton("Show on map", Modifier.fillMaxWidth()) { onShowOnMap(at) } }
        if (correcting) {
            Correction(s, onDone = { decided -> correcting = false; decided?.let(app.store::record) })
        } else {
            Verdicts(onAccept = { app.store.record(Event.Decided(s.id, Verdict.ACCEPTED)) },
                onCorrect = { correcting = true },
                onReject = { app.store.record(Event.Decided(s.id, Verdict.REJECTED)) })
        }
    }
}

@Composable
private fun Verdicts(onAccept: () -> Unit, onCorrect: () -> Unit, onReject: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        BigButton("Accept", Modifier.weight(1f), onClick = onAccept)
        PlainButton("Correct", Modifier.weight(1f), onClick = onCorrect)
        PlainButton("Reject", Modifier.weight(1f), onClick = onReject)
    }
}

@Composable
private fun Evidence(app: EkigereApp, s: Suggestion, state: LandState) {
    val photoHeight = if (s.evidence.size == 1) BIG_PHOTO else SMALL_PHOTO
    s.evidence.take(MAX_EVIDENCE_SHOWN).forEach { id ->
        val obs = state.observations[id]
        if (obs == null) {
            Text("This item was removed.", style = SMALL)
        } else {
            EvidenceItem(app, obs, photoHeight)
        }
    }
    val hidden = s.evidence.size - MAX_EVIDENCE_SHOWN
    if (hidden > 0) Text("And $hidden more.", style = SMALL)
}

@Composable
private fun EvidenceItem(app: EkigereApp, obs: Observation, photoHeight: androidx.compose.ui.unit.Dp) {
    val file = obs.file?.let(app.store::mediaFile)?.takeIf { it.isFile }
    when {
        file == null && obs.kind != ObservationKind.MARKER -> Text("The file is missing.", style = SMALL)
        obs.kind == ObservationKind.PHOTO -> PhotoView(file!!, photoHeight)
        obs.kind == ObservationKind.VOICE -> NotePlayer(file!!)
        else -> Text("Marker ${obs.name ?: obs.marker?.label.orEmpty()}", style = BODY)
    }
    val where = obs.position?.let { "Position within %.0f m.".format(it.accuracyM) } ?: "No position was saved."
    val note = obs.note.takeIf { it.isNotBlank() }?.let { " Note: $it" }.orEmpty()
    val tags = obs.tags.takeIf { it.isNotEmpty() }?.joinToString { it.label }?.let { " Your tags: $it." }.orEmpty()
    Text("${shortTime(obs.atMs)}. $where$tags$note", style = SMALL)
}

/** Returns the correction to record, or null when the user went back without one. */
@Composable
private fun Correction(s: Suggestion, onDone: (Event.Decided?) -> Unit) {
    if (s.source == SuggestionSource.PHOTO_TAG) {
        Text("Pick the right tag", style = BODY)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            LandTag.entries.filter { it != s.tag }.forEach { tag ->
                PlainButton(tag.label) { onDone(Event.Decided(s.id, Verdict.CORRECTED, correctedTag = tag)) }
            }
        }
    } else {
        var text by remember { mutableStateOf(s.text) }
        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), textStyle = BODY, label = { Text("Edit the text", style = SMALL) })
        BigButton("Save the correction", Modifier.fillMaxWidth(), enabled = text.isNotBlank()) {
            onDone(Event.Decided(s.id, Verdict.CORRECTED, correctedText = text.trim()))
        }
    }
    PlainButton("Go back", Modifier.fillMaxWidth()) { onDone(null) }
}
