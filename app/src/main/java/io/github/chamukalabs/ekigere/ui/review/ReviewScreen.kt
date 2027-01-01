package io.github.chamukalabs.ekigere.ui.review

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.chamukalabs.ekigere.EkigereApp
import io.github.chamukalabs.ekigere.core.LandState
import io.github.chamukalabs.ekigere.core.LatLon
import io.github.chamukalabs.ekigere.core.ObservationKind
import io.github.chamukalabs.ekigere.reads.ReadProgress
import io.github.chamukalabs.ekigere.reads.Reader
import io.github.chamukalabs.ekigere.reads.WALK_OPEN
import io.github.chamukalabs.ekigere.ui.LandColors

private const val MS_PER_S = 1000.0

/** Reading stops when this screen closes: the models only run while someone is here to see it. */
@Composable
fun ReviewScreen(app: EkigereApp, onClose: () -> Unit, onShowOnMap: (LatLon) -> Unit) {
    val reader = remember { Reader(app) }
    DisposableEffect(reader) { onDispose { reader.close() } }
    val progress by reader.progress.collectAsStateWithLifecycle()
    val state by app.store.state.collectAsStateWithLifecycle()
    val pending = state.suggestions.values.filter { it.decision == null }.sortedWith(compareBy({ it.atMs }, { it.id }))
    Column(
        Modifier.fillMaxSize().background(LandColors.PAPER).verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Suggestions to check", style = TITLE, modifier = Modifier.weight(1f))
            PlainButton("Close", onClick = onClose)
        }
        ReadControls(progress, walkOpen = state.openWalk != null, onRead = reader::start, onStop = reader::cancel)
        ReadLog(progress, state)
        val current = pending.firstOrNull()
        if (current == null) {
            Text("Nothing to check right now.", style = HEADING)
        } else {
            Text(if (pending.size == 1) "1 suggestion to check" else "${pending.size} suggestions to check", style = BODY)
            key(current.id) { SuggestionCard(app, current, state, onShowOnMap) }
        }
    }
}

@Composable
private fun ReadControls(progress: ReadProgress, walkOpen: Boolean, onRead: () -> Unit, onStop: () -> Unit) {
    when {
        progress.running -> {
            Text("Reading ${progress.done} of ${progress.total}", style = HEADING)
            val fraction = if (progress.total == 0) 0f else progress.done.toFloat() / progress.total
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth(),
                color = LandColors.INK,
                trackColor = LandColors.LINE,
            )
            BigButton("Stop reading", Modifier.fillMaxWidth(), onClick = onStop)
        }
        walkOpen -> Text(WALK_OPEN, style = HEADING)
        else -> BigButton("Read new photos and notes", Modifier.fillMaxWidth(), onClick = onRead)
    }
    progress.messages.forEach { Text(it, style = BODY) }
}

@Composable
private fun ReadLog(progress: ReadProgress, state: LandState) {
    if (progress.items.isEmpty()) return
    Text("Read so far", style = HEADING)
    progress.items.forEach { item ->
        val kind = if (item.kind == ObservationKind.VOICE) "Note" else "Photo"
        val taken = state.observations[item.observationId]?.let { " from ${shortTime(it.atMs)}" }.orEmpty()
        val seconds = "%.1f s".format(item.ms / MS_PER_S)
        Text("$kind$taken took $seconds. ${item.outcome}", style = SMALL)
    }
}
