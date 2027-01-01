package io.github.chamukalabs.ekigere.ui.capture

import android.graphics.Bitmap
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.chamukalabs.ekigere.EkigereApp
import io.github.chamukalabs.ekigere.capture3d.Grey
import io.github.chamukalabs.ekigere.capture3d.Overlaps
import io.github.chamukalabs.ekigere.capture3d.View
import io.github.chamukalabs.ekigere.core.SIDES
import io.github.chamukalabs.ekigere.core.photosIn
import io.github.chamukalabs.ekigere.core.reviewOf
import io.github.chamukalabs.ekigere.core.setAdvice
import io.github.chamukalabs.ekigere.ui.LandColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

private const val LOOK_EVERY_MS = 400L
private const val LONG_SIDE_PX = 480
private const val BAR_LEVEL = 10
private const val RED_WEIGHT = 77
private const val GREEN_WEIGHT = 150
private const val BLUE_WEIGHT = 29
private const val WEIGHT_SHIFT = 8

/**
 * Compares what the camera sees with the last saved photo of a 3D set, several times a second. What is kept with a photo
 * is measured between the saved files, one after the other, so a shot that failed never counts as the last one.
 */
class SetGuide(private val app: EkigereApp, val setId: String) {
    /** Written by the photo saver and read by the preview loop. */
    @Volatile
    private var last: View? = null

    /** Null before the first photo and until the first look. */
    var share by mutableStateOf<Float?>(null)
        private set

    fun viewOf(photo: File): View? = decodeUpright(photo, LONG_SIDE_PX)?.let { Overlaps.view(greyOf(it)) }

    fun shareWithLast(view: View): Float? = (last ?: loadLast())?.let { Overlaps.between(it, view).share }

    fun saved(view: View) {
        last = view
    }

    /** A set can be continued later, from its last saved photo. */
    private fun loadLast(): View? =
        app.store.state.value.photosIn(setId).lastOrNull()?.file?.let { viewOf(app.store.mediaFile(it)) }

    suspend fun start() = withContext(Dispatchers.Default) {
        val found = loadLast()
        if (last == null) last = found
    }

    suspend fun look(preview: PreviewView) {
        val frame = preview.bitmap ?: return
        val against = last ?: return
        val now = withContext(Dispatchers.Default) { Overlaps.between(against, Overlaps.view(greyOf(frame))) }
        // A photo saved meanwhile makes this answer about the wrong photo.
        if (against === last) share = now.share
    }
}

@Composable
fun SetGuideLoop(guide: SetGuide, preview: PreviewView) {
    LaunchedEffect(guide) {
        guide.start()
        while (true) {
            guide.look(preview)
            delay(LOOK_EVERY_MS)
        }
    }
}

@Composable
fun SetGuidePanel(app: EkigereApp, guide: SetGuide, modifier: Modifier = Modifier) {
    val state by app.store.state.collectAsStateWithLifecycle()
    val review = state.reviewOf(guide.setId)
    Column(
        modifier.background(LandColors.INK, RoundedCornerShape(12.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(state.photoSets[guide.setId]?.subject.orEmpty(), color = LandColors.PAPER, fontSize = BODY)
        Text(setAdvice(guide.share), color = LandColors.PAPER, fontSize = TITLE, fontWeight = FontWeight.Bold)
        Text("Photos: ${review.photos}. Directions: ${review.sides} of $SIDES. Weak joins: ${review.weakLinks}.", color = LandColors.PAPER, fontSize = BODY)
    }
}

/** Small and grey, without the black bars the preview has beside the picture. */
internal fun greyOf(source: Bitmap): Grey {
    val scale = LONG_SIDE_PX.toFloat() / maxOf(source.width, source.height)
    val small = Bitmap.createScaledBitmap(source, (source.width * scale).toInt().coerceAtLeast(1), (source.height * scale).toInt().coerceAtLeast(1), true)
    val w = small.width
    val h = small.height
    val pixels = IntArray(w * h).also { small.getPixels(it, 0, w, 0, 0, w, h) }
    val grey = IntArray(w * h) { i ->
        val c = pixels[i]
        ((c shr 16 and 0xFF) * RED_WEIGHT + (c shr 8 and 0xFF) * GREEN_WEIGHT + (c and 0xFF) * BLUE_WEIGHT) shr WEIGHT_SHIFT
    }
    return withoutBars(Grey(w, h, grey))
}

internal fun withoutBars(g: Grey): Grey {
    val columns = (0 until g.width).filter { x -> (0 until g.height).any { y -> g.values[y * g.width + x] > BAR_LEVEL } }
    val rows = (0 until g.height).filter { y -> (0 until g.width).any { x -> g.values[y * g.width + x] > BAR_LEVEL } }
    if (columns.isEmpty() || rows.isEmpty()) return g
    val left = columns.first()
    val top = rows.first()
    val width = columns.last() - left + 1
    val height = rows.last() - top + 1
    return Grey(width, height, IntArray(width * height) { i -> g.values[(top + i / width) * g.width + left + i % width] })
}
