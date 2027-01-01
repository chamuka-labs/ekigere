package io.github.chamukalabs.ekigere.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

object LandColors {
    val INK = Color(0xFF000000)
    val PAPER = Color(0xFFFFFFFF)
    val MUTED = Color(0xFF555555)
    val LINE = Color(0xFFD0D2D3)

    /** Chamuka brand fills. Always under black: neither can be read as text on white. */
    val BRAND_GREEN = Color(0xFF22FF37)
    val BRAND_BLUE = Color(0xFF00ADEE)

    /** The map ground when there is no image. */
    val GROUND = Color(0xFFE6E6E6)
    val OLD_TRACK = Color(0xFF6E6E6E)

    /** Danger, on every map and list. Nothing else may use it. */
    val AVOID = Color(0xFFD50000)
}

/** The colour as #RRGGBB for a map style. */
fun Color.hex(): String = "#%06X".format(toArgb() and 0xFFFFFF)
