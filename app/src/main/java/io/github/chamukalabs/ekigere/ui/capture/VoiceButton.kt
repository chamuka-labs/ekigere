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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.chamukalabs.ekigere.record.VoiceRecorder

/** Shorter than this, a press latches the recording on instead of holding it. */
const val LATCH_TAP_MS = 400L
private val BUTTON_HEIGHT = 128.dp
private val BUTTON_MAX_WIDTH = 520.dp
private val LEVEL_HEIGHT = 12.dp
private val CORNER = 24.dp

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

    val colors = MaterialTheme.colorScheme
    val label = when {
        latched -> "Recording ${clock(elapsed)}. Tap to stop."
        recording -> "Recording ${clock(elapsed)}. Release to stop."
        else -> "Hold to talk. Tap to keep it on."
    }
    Column(modifier.widthIn(max = BUTTON_MAX_WIDTH), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(BUTTON_HEIGHT)
                .background(if (recording) colors.onSurface else colors.surface, RoundedCornerShape(CORNER))
                .border(4.dp, colors.onSurface, RoundedCornerShape(CORNER))
                .semantics { contentDescription = label }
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
            Text(
                label,
                fontSize = TITLE,
                fontWeight = FontWeight.Bold,
                color = if (recording) colors.surface else colors.onSurface,
                modifier = Modifier.padding(16.dp),
            )
        }
        LevelBar(if (recording) level else 0f)
        failure?.let { Text(it, fontSize = BODY, fontWeight = FontWeight.Bold, color = colors.onSurface) }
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
private fun LevelBar(level: Float) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth().height(LEVEL_HEIGHT).background(colors.surfaceVariant)) {
        Box(Modifier.fillMaxWidth(level).fillMaxHeight().background(colors.onSurface))
    }
}
