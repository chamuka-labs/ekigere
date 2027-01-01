package io.github.chamukalabs.ekigere.ui.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.compose.ui.graphics.toArgb
import io.github.chamukalabs.ekigere.ui.LandColors
import io.github.chamukalabs.ekigere.ui.hex

object Src {
    const val OUTLINE = "outline"
    const val AREAS = "areas"
    const val AREA_LABELS = "area-labels"
    const val GHOST = "ghost"
    const val OLD_TRACKS = "old-tracks"
    const val LIVE_OLD = "live-old"
    const val LIVE_TAIL = "live-tail"
    const val OBSERVATIONS = "observations"
    const val REF_POINTS = "ref-points"
    const val FLAGS = "flags"
    const val ME_CIRCLE = "me-circle"
    const val ME_DOT = "me-dot"
    const val DRAWING = "drawing"
    const val AVOID_RINGS = "avoid-rings"
    const val AVOID_POINTS = "avoid-points"
    val ALL = listOf(
        OUTLINE, AREAS, AREA_LABELS, GHOST, OLD_TRACKS, LIVE_OLD, LIVE_TAIL, OBSERVATIONS, REF_POINTS, FLAGS,
        ME_CIRCLE, ME_DOT, DRAWING, AVOID_RINGS, AVOID_POINTS,
    )
}

object Layer {
    const val BACKGROUND = "background"
    const val IMAGE = "image"
    const val AREA_FILL = "area-fill"
    const val OBSERVATIONS = "observations"
    const val AVOID_POINTS = "avoid-points"
}

object Icon {
    const val PHOTO = "obs-photo"
    const val VOICE = "obs-voice"
    const val MARKER = "obs-marker"
    const val FLAG = "flag"
    const val AVOID = "avoid"
}

private const val ICON_DP = 26f
private const val LABEL_TEXT_DP = 17f
private const val LABEL_PAD_DP = 6f
private const val STROKE_DP = 3f

/** No glyphs, sprites or urls: everything the map shows is local, and the tablet never goes online. */
object MapStyle {
    fun json(): String {
        val sources = Src.ALL.joinToString(",") { """"$it":{"type":"geojson","data":$EMPTY_COLLECTION}""" }
        return """{"version":8,"name":"land","sources":{$sources},"layers":[${layers().joinToString(",")}]}"""
    }

    private val ink = LandColors.INK.hex()
    private val paper = LandColors.PAPER.hex()
    private val muted = LandColors.MUTED.hex()
    private val avoid = LandColors.AVOID.hex()

    private fun layers() = listOf(
        """{"id":"${Layer.BACKGROUND}","type":"background","paint":{"background-color":"${LandColors.GROUND.hex()}"}}""",
        line("outline-casing", Src.OUTLINE, ink, "5"),
        line("outline", Src.OUTLINE, paper, "3", dash = "[2,2]"),
        """{"id":"${Layer.AREA_FILL}","type":"fill","source":"${Src.AREAS}","paint":{"fill-color":"$paper",""" +
            """"fill-opacity":["match",["get","status"],"built",0.3,"planned",0.2,0.1]}}""",
        line("area-casing", Src.AREAS, paper, statusWidth(3)),
        line("area-walked", Src.AREAS, ink, statusWidth(0), filter = """["==",["get","method"],"walked"]"""),
        line("area-drawn", Src.AREAS, ink, statusWidth(0), dash = "[2,1.5]", filter = """["!=",["get","method"],"walked"]"""),
        icons("area-labels", Src.AREA_LABELS, overlap = false),
        line("ghost", Src.GHOST, muted, "3", dash = "[1,1]", opacity = 0.8),
        line("old-tracks", Src.OLD_TRACKS, LandColors.OLD_TRACK.hex(), "2"),
        line("live-old-casing", Src.LIVE_OLD, paper, "8"),
        line("live-tail-casing", Src.LIVE_TAIL, paper, "8"),
        line("live-old", Src.LIVE_OLD, ink, "5"),
        line("live-tail", Src.LIVE_TAIL, ink, "5"),
        icons(Layer.OBSERVATIONS, Src.OBSERVATIONS, overlap = true),
        icons("ref-points", Src.REF_POINTS, overlap = true),
        icons("flags", Src.FLAGS, overlap = true),
        """{"id":"me-circle-fill","type":"fill","source":"${Src.ME_CIRCLE}","paint":{"fill-color":"$ink","fill-opacity":0.12}}""",
        line("me-circle-line", Src.ME_CIRCLE, ink, "1.5"),
        """{"id":"me-dot","type":"circle","source":"${Src.ME_DOT}","paint":{"circle-radius":10,"circle-color":"$ink",""" +
            """"circle-stroke-color":"$paper","circle-stroke-width":4}}""",
        line("drawing-line", Src.DRAWING, ink, "4", filter = """["==",["geometry-type"],"LineString"]"""),
        """{"id":"drawing-points","type":"circle","source":"${Src.DRAWING}","filter":["==",["geometry-type"],"Point"],""" +
            """"paint":{"circle-radius":8,"circle-color":"$paper","circle-stroke-color":"$ink","circle-stroke-width":3}}""",
        """{"id":"avoid-ring-fill","type":"fill","source":"${Src.AVOID_RINGS}","paint":{"fill-color":"$avoid","fill-opacity":0.15}}""",
        line("avoid-ring", Src.AVOID_RINGS, avoid, "3"),
        icons(Layer.AVOID_POINTS, Src.AVOID_POINTS, overlap = true),
    )

    private fun statusWidth(extra: Int) =
        """["match",["get","status"],"built",${5 + extra},"planned",${4 + extra},${3 + extra}]"""

    private fun line(id: String, source: String, color: String, width: String, dash: String? = null, filter: String? = null, opacity: Double = 1.0): String {
        val dashPart = dash?.let { ""","line-dasharray":$it""" }.orEmpty()
        val filterPart = filter?.let { ""","filter":$it""" }.orEmpty()
        // Round caps grow each dash by half a line width at both ends, which fills the gaps of a dashed line.
        val cap = if (dash == null) "round" else "butt"
        return """{"id":"$id","type":"line","source":"$source"$filterPart,"layout":{"line-join":"round","line-cap":"$cap"},""" +
            """"paint":{"line-color":"$color","line-width":$width,"line-opacity":$opacity$dashPart}}"""
    }

    private fun icons(id: String, source: String, overlap: Boolean) =
        """{"id":"$id","type":"symbol","source":"$source","layout":{"icon-image":["get","icon"],""" +
            """"icon-allow-overlap":$overlap,"icon-ignore-placement":$overlap}}"""
}

/** Shapes, not only colour, tell the kinds apart in bright sun. */
object MapIcons {
    fun all(density: Float): Map<String, Bitmap> = mapOf(
        Icon.PHOTO to shape(density) { c, r, fill, stroke -> c.drawCircle(r, r, r * 0.8f, fill); c.drawCircle(r, r, r * 0.8f, stroke) },
        Icon.VOICE to shape(density) { c, r, fill, stroke -> square(c, r, fill, stroke) },
        Icon.MARKER to shape(density) { c, r, fill, stroke -> polygon(c, r, fill, stroke, TRIANGLE) },
        Icon.FLAG to shape(density, LandColors.PAPER.toArgb(), LandColors.INK.toArgb()) { c, r, fill, stroke -> polygon(c, r, fill, stroke, DIAMOND) },
        Icon.AVOID to avoid(density),
    )

    private val TRIANGLE = listOf(0f to -0.85f, 0.85f to 0.7f, -0.85f to 0.7f)
    private val DIAMOND = listOf(0f to -0.9f, 0.9f to 0f, 0f to 0.9f, -0.9f to 0f)

    private fun shape(density: Float, fillColor: Int = LandColors.INK.toArgb(), strokeColor: Int = LandColors.PAPER.toArgb(), draw: (Canvas, Float, Paint, Paint) -> Unit): Bitmap {
        val size = (ICON_DP * density).toInt()
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fillColor }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = strokeColor; style = Paint.Style.STROKE; strokeWidth = STROKE_DP * density }
        draw(Canvas(bitmap), size / 2f, fill, stroke)
        return bitmap
    }

    private fun square(c: Canvas, r: Float, fill: Paint, stroke: Paint) {
        val rect = RectF(r * 0.25f, r * 0.25f, r * 1.75f, r * 1.75f)
        c.drawRect(rect, fill)
        c.drawRect(rect, stroke)
    }

    private fun polygon(c: Canvas, r: Float, fill: Paint, stroke: Paint, corners: List<Pair<Float, Float>>) {
        val path = Path()
        corners.forEachIndexed { i, (x, y) -> if (i == 0) path.moveTo(r + x * r, r + y * r) else path.lineTo(r + x * r, r + y * r) }
        path.close()
        c.drawPath(path, fill)
        c.drawPath(path, stroke)
    }

    private fun avoid(density: Float): Bitmap = shape(density * 1.4f, LandColors.AVOID.toArgb()) { c, r, fill, stroke ->
        c.drawCircle(r, r, r * 0.85f, fill)
        c.drawCircle(r, r, r * 0.85f, stroke)
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = LandColors.PAPER.toArgb(); textSize = r * 1.3f; textAlign = Paint.Align.CENTER; isFakeBoldText = true
        }
        c.drawText("!", r, r - (text.ascent() + text.descent()) / 2, text)
    }

    /** Text drawn into a bitmap, since the style has no glyphs. */
    fun label(text: String, density: Float): Bitmap {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = LandColors.INK.toArgb(); textSize = LABEL_TEXT_DP * density; isFakeBoldText = true
        }
        val pad = LABEL_PAD_DP * density
        val width = (paint.measureText(text) + 2 * pad).toInt().coerceAtLeast(1)
        val height = (paint.descent() - paint.ascent() + 2 * pad).toInt()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val box = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = LandColors.PAPER.toArgb() }
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = LandColors.INK.toArgb(); style = Paint.Style.STROKE; strokeWidth = density }
        val rect = RectF(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawRoundRect(rect, pad, pad, box)
        canvas.drawRoundRect(rect, pad, pad, border)
        canvas.drawText(text, pad, pad - paint.ascent(), paint)
        return bitmap
    }
}
