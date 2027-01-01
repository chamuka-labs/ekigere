package io.github.chamukalabs.ekigere.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

object LandColors {
    val INK = Color(0xFF111111)
    val PAPER = Color(0xFFFFFFFF)
    val MUTED = Color(0xFF5C5C5C)
    val LINE = Color(0xFFD0D0D0)

    /** The map ground when there is no image. */
    val GROUND = Color(0xFFE6E6E6)
    val OLD_TRACK = Color(0xFF6E6E6E)

    /** Danger, on every map and list. Nothing else may use it. */
    val AVOID = Color(0xFFD50000)
}

/** The colour as #RRGGBB for a map style. */
fun Color.hex(): String = "#%06X".format(toArgb() and 0xFFFFFF)
