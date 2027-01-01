package io.github.chamukalabs.ekigere.ui.review

import android.media.MediaPlayer
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.chamukalabs.ekigere.core.Zone
import io.github.chamukalabs.ekigere.reads.decodeUpright
import io.github.chamukalabs.ekigere.ui.LandColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.format.DateTimeFormatter

val TOUCH_MIN = 72.dp
val BODY = TextStyle(fontSize = 20.sp, color = LandColors.INK)
val SMALL = TextStyle(fontSize = 18.sp, color = LandColors.MUTED)
val HEADING = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.Bold, color = LandColors.INK)
val TITLE = TextStyle(fontSize = 32.sp, fontWeight = FontWeight.Bold, color = LandColors.INK)
private const val PREVIEW_MIN_SIDE = 720

private val SHORT_TIME = DateTimeFormatter.ofPattern("d MMM HH:mm")

fun shortTime(atMs: Long): String = SHORT_TIME.withZone(Zone.current).format(Instant.ofEpochMilli(atMs))

@Composable
fun BigButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = TOUCH_MIN),
        colors = ButtonDefaults.buttonColors(containerColor = LandColors.INK, contentColor = LandColors.PAPER),
    ) { Text(text, fontSize = BODY.fontSize) }
}

@Composable
fun PlainButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = TOUCH_MIN),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = LandColors.INK),
    ) { Text(text, fontSize = BODY.fontSize) }
}

/** Decoded smaller than full size and off the main thread; the original file is never touched. */
@Composable
fun PhotoView(file: File, height: Dp) {
    val bitmap by produceState<ImageBitmap?>(null, file) {
        value = withContext(Dispatchers.IO) {
            runCatching { decodeUpright(file, PREVIEW_MIN_SIDE)?.asImageBitmap() }.getOrNull()
        }
    }
    val image = bitmap
    if (image == null) {
        Text("Opening the photo.", style = SMALL)
        return
    }
    Image(image, contentDescription = "Photo", modifier = Modifier.fillMaxWidth().height(height), contentScale = ContentScale.Fit)
}

@Composable
fun NotePlayer(file: File) {
    val player = remember(file) { MediaPlayer() }
    var prepared by remember(file) { mutableStateOf(false) }
    var playing by remember(file) { mutableStateOf(false) }
    var failed by remember(file) { mutableStateOf(false) }
    DisposableEffect(player) { onDispose { player.release() } }
    if (failed) {
        Text("This note cannot be played.", style = BODY)
        return
    }
    BigButton(if (playing) "Pause the note" else "Play the note") {
        runCatching {
            if (!prepared) prepare(player, file) { playing = false }
            prepared = true
            if (playing) player.pause() else player.start()
            playing = !playing
        }.onFailure { failed = true }
    }
}

private fun prepare(player: MediaPlayer, file: File, onEnd: () -> Unit) {
    player.setDataSource(file.path)
    player.setOnCompletionListener { onEnd() }
    player.prepare()
}
