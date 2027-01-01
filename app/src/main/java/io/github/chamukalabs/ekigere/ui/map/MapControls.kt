package io.github.chamukalabs.ekigere.ui.map

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.chamukalabs.ekigere.ui.CORNER
import io.github.chamukalabs.ekigere.ui.Icons
import io.github.chamukalabs.ekigere.ui.LandColors
import io.github.chamukalabs.ekigere.ui.Space
import io.github.chamukalabs.ekigere.ui.Tile
import io.github.chamukalabs.ekigere.ui.Type

private val CONTROLS_WIDTH = 92.dp
private val LEGEND_WIDTH = 360.dp

@Composable
internal fun MapControls(controller: MapController, status: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().padding(Space.M)) {
        Box(Modifier.align(Alignment.TopStart)) { status() }
        legend(controller).takeIf { it.isNotEmpty() }?.let { lines ->
            Surface(Modifier.align(Alignment.BottomStart).padding(end = CONTROLS_WIDTH + Space.M).widthIn(max = LEGEND_WIDTH), color = LandColors.PAPER, shape = CORNER) {
                Column(Modifier.padding(horizontal = Space.M, vertical = Space.S)) { lines.forEach { Text(it, style = Type.SMALL) } }
            }
        }
        Surface(Modifier.align(Alignment.BottomEnd).width(CONTROLS_WIDTH), color = LandColors.PAPER, shape = CORNER) {
            Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
                val wide = Modifier.fillMaxWidth()
                if (!controller.landPack?.images.isNullOrEmpty()) Tile("Image", Icons.LAYERS, { nextImage(controller) }, wide)
                Tile("All land", Icons.FIT, { controller.fitLand() }, wide)
                Tile(if (controller.follow) "Following" else "Find me", Icons.ME, { controller.centerOnMe() }, wide, on = controller.follow, onColor = LandColors.BRAND_BLUE)
            }
        }
    }
}

/** What the picture under the map is, and how far its lines can be trusted. */
private fun legend(controller: MapController): List<String> {
    val pack = controller.landPack ?: return emptyList()
    val image = pack.images.firstOrNull { it.id == controller.selectedImageId }
    return buildList {
        if (image != null) add(if (image.date in image.label) image.label else "${image.label}, ${image.date}")
        else if (pack.images.isNotEmpty()) add("No image")
        if (pack.outline.isNotEmpty()) add("Dashed white line: ${pack.outlineLabel}")
        image?.credit?.takeIf { it.isNotBlank() }?.let(::add)
    }
}

/** Cycles through the images and then no image, so the areas can be seen on a plain ground. */
private fun nextImage(controller: MapController) {
    val ids = controller.landPack?.images.orEmpty().map { it.id } + listOf(null)
    val next = (ids.indexOf(controller.selectedImageId) + 1) % ids.size
    controller.selectedImageId = ids[next]
}
