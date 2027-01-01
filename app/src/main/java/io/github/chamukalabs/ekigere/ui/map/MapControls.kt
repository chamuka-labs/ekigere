package io.github.chamukalabs.ekigere.ui.map

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.chamukalabs.ekigere.ui.LandColors

internal val TOUCH_MIN = 72.dp
internal val TEXT_SIZE = 18.sp
private val EDGE = 16.dp
private val GAP = 12.dp
private val CONTROL_WIDTH = 200.dp

@Composable
internal fun MapControls(controller: MapController, status: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().padding(EDGE)) {
        Column(Modifier.align(Alignment.TopStart), verticalArrangement = Arrangement.spacedBy(GAP)) {
            status()
            controller.landPack?.takeIf { it.outline.isNotEmpty() }?.let { Note("Dashed white line: ${it.outlineLabel}") }
            imageCredit(controller)?.let { Note(it) }
        }
        Column(Modifier.align(Alignment.BottomEnd), verticalArrangement = Arrangement.spacedBy(GAP)) {
            if (!controller.landPack?.images.isNullOrEmpty()) MapButton(imageButtonText(controller)) { nextImage(controller) }
            MapButton("Fit land") { controller.fitLand() }
            MapButton(if (controller.follow) "Following me" else "Center on me", filled = controller.follow) { controller.centerOnMe() }
        }
    }
}

@Composable
internal fun MapButton(text: String, filled: Boolean = false, onClick: () -> Unit) {
    val modifier = Modifier.heightIn(min = TOUCH_MIN).widthIn(min = CONTROL_WIDTH)
    if (filled) {
        Button(onClick, modifier, colors = ButtonDefaults.buttonColors(containerColor = LandColors.BRAND_BLUE, contentColor = LandColors.INK)) {
            Text(text, fontSize = TEXT_SIZE)
        }
    } else {
        OutlinedButton(onClick, modifier, colors = ButtonDefaults.outlinedButtonColors(containerColor = LandColors.PAPER, contentColor = LandColors.INK)) {
            Text(text, fontSize = TEXT_SIZE)
        }
    }
}

@Composable
internal fun Note(text: String) {
    Surface(color = LandColors.PAPER, contentColor = LandColors.INK, shape = ButtonDefaults.shape) {
        Text(text, fontSize = TEXT_SIZE, modifier = Modifier.padding(horizontal = EDGE, vertical = 8.dp))
    }
}

private fun imageButtonText(controller: MapController): String {
    val image = controller.landPack?.images?.firstOrNull { it.id == controller.selectedImageId } ?: return "Image: none"
    return if (image.date in image.label) image.label else "${image.label}, ${image.date}"
}

private fun imageCredit(controller: MapController): String? =
    controller.landPack?.images?.firstOrNull { it.id == controller.selectedImageId }?.credit?.takeIf { it.isNotBlank() }

/** Cycles through the images and then no image, so the areas can be seen on a plain ground. */
private fun nextImage(controller: MapController) {
    val ids = controller.landPack?.images.orEmpty().map { it.id } + listOf(null)
    val next = (ids.indexOf(controller.selectedImageId) + 1) % ids.size
    controller.selectedImageId = ids[next]
}
