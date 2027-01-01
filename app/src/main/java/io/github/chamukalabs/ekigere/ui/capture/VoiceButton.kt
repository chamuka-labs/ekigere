package io.github.chamukalabs.ekigere.ui.capture

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.chamukalabs.ekigere.record.VoiceRecorder
import io.github.chamukalabs.ekigere.ui.CORNER
import io.github.chamukalabs.ekigere.ui.Icons
import io.github.chamukalabs.ekigere.ui.LandColors
import io.github.chamukalabs.ekigere.ui.Space
import io.github.chamukalabs.ekigere.ui.Type

/** Shorter than this, a press latches the recording on instead of holding it. */
const val LATCH_TAP_MS = 400L
private val BUTTON_HEIGHT = 112.dp
private val LEVEL_HEIGHT = 8.dp
private val MIC = 30.dp

/** Hold to talk, release to stop. A quick tap keeps it on until the next tap. */
@Composable
fun VoiceButton(recorder: VoiceRecorder, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val recordingId by recorder.recordingId.collectAsStateWithLifecycle()
    val level by recorder.level.collectAsStateWithLifecycle()
    val elapsed by recorder.elapsedMs.collectAsStateWithLifecycle()
    val failure by recorder.failure.collectAsStateWithLifecycle()
    var latched by remember { mutableStateOf(false) }
    val recording = recordingId != null
    LaunchedEffect(recording) { if (!recording) latched = false }

    val start = { if (recorder.start()) vibrate(context) }
    val stop = {
        if (recorder.isRecording) {
            recorder.stop()
            vibrate(context)
        }
    }
    DisposableEffect(recorder) { onDispose { recorder.stop() } }

    val (title, hint) = when {
        latched -> clock(elapsed) to "Tap to stop"
        recording -> clock(elapsed) to "Release to stop"
        else -> "Hold to talk" to "Tap to keep it on"
    }
    val ink = if (recording) LandColors.PAPER else LandColors.INK
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Space.S)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(BUTTON_HEIGHT)
                .background(if (recording) LandColors.INK else LandColors.PAPER, CORNER)
                .border(3.dp, LandColors.INK, CORNER)
                .semantics { contentDescription = if (recording) "Recording $title. $hint." else "$title. $hint." }
                .pointerInput(recorder) {
                    awaitEachGesture {
                        awaitFirstDown().consume()
                        val wasLatched = latched
                        val downAt = System.currentTimeMillis()
                        if (wasLatched) {
                            latched = false
                            stop()
                        } else {
                            start()
                        }
                        holdUntilUp()
                        if (wasLatched || !recorder.isRecording) return@awaitEachGesture
                        if (System.currentTimeMillis() - downAt < LATCH_TAP_MS) latched = true else stop()
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.MIC, null, Modifier.size(MIC), tint = ink)
                Text(title, style = Type.STRONG.copy(color = ink))
                Text(hint, style = Type.SMALL.copy(color = ink))
            }
            // Inside the button, so nothing below it moves when a note starts.
            if (recording) LevelBar(level, Modifier.align(Alignment.BottomCenter))
        }
        failure?.let { Text(it, style = Type.STRONG) }
    }
}

/** Takes every movement for itself: a finger that slides while walking must not scroll the page and cut the note short. */
private suspend fun AwaitPointerEventScope.holdUntilUp() {
    do {
        val event = awaitPointerEvent()
        event.changes.forEach { it.consume() }
    } while (event.changes.any { it.pressed })
}

@Composable
private fun LevelBar(level: Float, modifier: Modifier) {
    Box(modifier.padding(horizontal = Space.L, vertical = Space.S).fillMaxWidth().height(LEVEL_HEIGHT)) {
        Box(Modifier.fillMaxWidth(level.coerceIn(0f, 1f)).fillMaxHeight().background(LandColors.BRAND_GREEN, CORNER))
    }
}
