package io.github.chamukalabs.ekigere.ui.review

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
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
import io.github.chamukalabs.ekigere.ui.Icons
import io.github.chamukalabs.ekigere.ui.LandColors
import io.github.chamukalabs.ekigere.ui.MainButton
import io.github.chamukalabs.ekigere.ui.PlainButton
import io.github.chamukalabs.ekigere.ui.Section
import io.github.chamukalabs.ekigere.ui.Sheet
import io.github.chamukalabs.ekigere.ui.Type

private const val MS_PER_S = 1000.0
private val READING_WIDTH = 760.dp

/** Reading stops when this screen closes: the models only run while someone is here to see it. */
@Composable
fun ReviewScreen(app: EkigereApp, onClose: () -> Unit, onShowOnMap: (LatLon) -> Unit) {
    val reader = remember { Reader(app) }
    DisposableEffect(reader) { onDispose { reader.close() } }
    val progress by reader.progress.collectAsStateWithLifecycle()
    val state by app.store.state.collectAsStateWithLifecycle()
    val pending = state.suggestions.values.filter { it.decision == null }.sortedWith(compareBy({ it.atMs }, { it.id }))
    val left = if (pending.isEmpty()) "Nothing to check right now" else "${pending.size} to check"
    // A surface, because a plain box lets taps on its margins through to the buttons underneath.
    Surface(Modifier.fillMaxSize(), color = LandColors.PAPER) {
        Box(Modifier.safeDrawingPadding().wrapContentWidth().widthIn(max = READING_WIDTH)) {
            Sheet("Suggestions", onClose, left) {
                ReadControls(progress, walkOpen = state.openWalk != null, onRead = reader::start, onStop = reader::cancel)
                pending.firstOrNull()?.let { current -> key(current.id) { SuggestionCard(app, current, state, onShowOnMap) } }
                ReadLog(progress, state)
            }
        }
    }
}

@Composable
private fun ReadControls(progress: ReadProgress, walkOpen: Boolean, onRead: () -> Unit, onStop: () -> Unit) {
    when {
        progress.running -> {
            Text("Reading ${progress.done} of ${progress.total}", style = Type.SECTION)
            val fraction = if (progress.total == 0) 0f else progress.done.toFloat() / progress.total
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth(),
                color = LandColors.INK,
                trackColor = LandColors.LINE,
            )
            PlainButton("Stop reading", onStop, Modifier.fillMaxWidth(), Icons.STOP)
        }
        walkOpen -> Text(WALK_OPEN, style = Type.SECTION)
        else -> {
            Text("The app looks at new photos and listens to new notes on this device, and suggests tags and words. You decide on each one.", style = Type.BODY)
            MainButton("Read new photos and notes", onRead, Modifier.fillMaxWidth())
        }
    }
    progress.messages.forEach { Text(it, style = Type.BODY) }
}

@Composable
private fun ReadLog(progress: ReadProgress, state: LandState) {
    if (progress.items.isEmpty()) return
    Section("Read so far")
    progress.items.forEach { item ->
        val kind = if (item.kind == ObservationKind.VOICE) "Note" else "Photo"
        val taken = state.observations[item.observationId]?.let { " from ${shortTime(it.atMs)}" }.orEmpty()
        val seconds = "%.1f s".format(item.ms / MS_PER_S)
        Text("$kind$taken took $seconds. ${item.outcome}", style = Type.DETAIL)
    }
}
