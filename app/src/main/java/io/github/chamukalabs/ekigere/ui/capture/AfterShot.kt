package io.github.chamukalabs.ekigere.ui.capture

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.chamukalabs.ekigere.EkigereApp
import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.LandTag
import io.github.chamukalabs.ekigere.core.Observation
import io.github.chamukalabs.ekigere.ui.LandColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val THUMB_PX = 320
private const val OVERLAY_ALPHA = 0.7f
private val THUMB = 120.dp

/** The last photo as a small picture, with one tap tags. Each tap records a new annotation. */
@Composable
fun AfterShot(app: EkigereApp, taker: PhotoTaker, modifier: Modifier = Modifier) {
    val lastId by taker.lastSaved.collectAsStateWithLifecycle()
    val pending by taker.pending.collectAsStateWithLifecycle()
    val state by app.store.state.collectAsStateWithLifecycle()
    val observation = lastId?.let { state.observations[it] }
    if (observation == null && pending == 0) return
    Row(
        modifier.background(LandColors.INK.copy(alpha = OVERLAY_ALPHA), RoundedCornerShape(12.dp)).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        observation?.let { Thumbnail(app, it) }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val status = buildList {
                if (pending > 0) add("Saving $pending")
                if (observation != null && observation.position == null) add("Last photo saved without a position.")
            }
            if (status.isNotEmpty()) Text(status.joinToString(" "), color = LandColors.PAPER, fontSize = BODY)
            observation?.let { Row(Modifier.horizontalScroll(rememberScrollState())) { TagChips(app, it, wrap = false) } }
        }
    }
}

@Composable
private fun Thumbnail(app: EkigereApp, observation: Observation) {
    val bitmap by produceState<Bitmap?>(null, observation.id) {
        val file = observation.file?.let(app.store::mediaFile) ?: return@produceState
        value = withContext(Dispatchers.IO) { decodeUpright(file, THUMB_PX) }
    }
    bitmap?.let {
        Image(it.asImageBitmap(), "Last photo", Modifier.size(THUMB), contentScale = ContentScale.Crop)
    }
}

/** One chip per tag. A tap stores the observation's note with the changed tag set. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TagChips(app: EkigereApp, observation: Observation, wrap: Boolean = true) {
    val chips = @Composable {
        LandTag.entries.forEach { tag ->
            val on = tag in observation.tags
            FilterChip(
                selected = on,
                onClick = {
                    val tags = if (on) observation.tags - tag else observation.tags + tag
                    app.store.record(Event.Annotated(observation.id, observation.note, tags))
                },
                label = { Text(tag.label, fontSize = BODY, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal) },
                modifier = Modifier.height(TOUCH).padding(end = 8.dp),
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = LandColors.PAPER,
                    labelColor = LandColors.INK,
                    selectedContainerColor = LandColors.BRAND_BLUE,
                    selectedLabelColor = LandColors.INK,
                ),
            )
        }
    }
    if (wrap) FlowRow { chips() } else Row { chips() }
}
