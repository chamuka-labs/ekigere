package io.github.chamukalabs.ekigere.ui

import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import io.github.chamukalabs.ekigere.core.MarkerType

private const val GRID = 24f

/** Line icons drawn for this app on a 24 by 24 grid, all with one stroke so they read as one set. */
object Icons {
    val CAMERA = icon("M4,8h3l2,-3h6l2,3h3v11h-16z M12,9.5a3.5,3.5 0,1 0,0 7a3.5,3.5 0,1 0,0 -7")
    val MIC = icon("M12,3a3,3 0,0 1,3 3v5a3,3 0,0 1,-6 0v-5a3,3 0,0 1,3 -3z M6,11a6,6 0,0 0,12 0 M12,17v4 M9,21h6")
    val PIN = icon("M12,21c-4,-5 -6,-8 -6,-11a6,6 0,0 1,12 0c0,3 -2,6 -6,11z M12,8a2,2 0,1 0,0 4a2,2 0,1 0,0 -4")
    val AREA = icon("M5,8L13,4L20,10L17,19L7,18z")
    val START = icon("M8,5l11,7l-11,7z")
    val STOP = icon("M7,7h10v10h-10z")
    val CHECK = icon("M4,12l5,5L20,6")
    val EXPORT = icon("M12,4v11 M7,11l5,5l5,-5 M5,20h14")
    val SETTINGS = icon("M4,7h9 M17,7h3 M4,17h3 M11,17h9 M15,5a2,2 0,1 0,0 4a2,2 0,1 0,0 -4 M9,15a2,2 0,1 0,0 4a2,2 0,1 0,0 -4")
    val LAYERS = icon("M12,4l8,4l-8,4l-8,-4z M4,12l8,4l8,-4 M4,16l8,4l8,-4")
    val FIT = icon("M4,9v-5h5 M15,4h5v5 M20,15v5h-5 M9,20h-5v-5")
    val ME = icon("M12,2v4 M12,18v4 M2,12h4 M18,12h4 M12,6a6,6 0,1 0,0 12a6,6 0,1 0,0 -12 M12,11.5v1")
    val CLOSE = icon("M6,6l12,12 M18,6l-12,12")
    val BACK = icon("M15,5l-7,7l7,7")
    val NEXT = icon("M9,5l7,7l-7,7")
    val EDIT = icon("M4,20l1,-5L16,4l4,4L9,19z")
    val CUBE = icon("M12,3l8,4.5v9l-8,4.5l-8,-4.5v-9z M4,7.5l8,4.5l8,-4.5 M12,12v9")
    val RULER = icon("M3,8h18v8h-18z M7,8v3 M11,8v4 M15,8v3")
    private val GATE = icon("M4,5v15 M20,5v15 M4,9h16 M4,16h16 M4,16L20,9")
    private val WATER = icon("M12,3c4,5 6,8 6,11a6,6 0,0 1,-12 0c0,-3 2,-6 6,-11z")
    private val SHED = icon("M3,11l9,-7l9,7 M5,10v10h14v-10 M10,20v-6h4v6")
    private val ROAD = icon("M8,4L4,20 M16,4l4,16 M12,5v3 M12,11v3 M12,17v3")
    private val MARK = icon("M12,4l8,15h-16z M12,12v3")
    private val AVOID = icon("M12,4a8,8 0,1 0,0 16a8,8 0,1 0,0 -16 M6.5,6.5l11,11")
    private val CORNER = icon("M5,4v15h15")

    fun of(type: MarkerType): ImageVector = when (type) {
        MarkerType.CORNER -> CORNER
        MarkerType.GATE -> GATE
        MarkerType.WATER -> WATER
        MarkerType.SHED -> SHED
        MarkerType.ROAD -> ROAD
        MarkerType.MARK -> MARK
        MarkerType.AVOID -> AVOID
        MarkerType.OTHER -> PIN
    }
}

private fun icon(path: String): ImageVector =
    ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = GRID, viewportHeight = GRID)
        .addPath(addPathNodes(path), stroke = SolidColor(LandColors.INK), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
        .build()
