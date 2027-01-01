package io.github.chamukalabs.ekigere.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream

/** Worst accuracy a fix may have to become part of a walked outline. */
const val OUTLINE_MAX_ACCURACY_M = 15f

/** Walked lines are smoothed this much when the outline is made. At 3 m a round yard 80 m across lost 6% of its area. */
const val OUTLINE_SIMPLIFY_M = 1.0

/** A gap this big between the end and the start of a walk means the loop was probably not closed. */
const val OUTLINE_CLOSE_WARN_M = 25.0

const val OUTLINE_MIN_POINTS = 3

/** Fixes closer than this to the last one are GPS jitter while standing still. */
private const val MIN_STEP_M = 1.0

@Serializable
data class DraftPoint(val lat: Double, val lon: Double, val accuracyM: Float? = null, val corner: Boolean = false) {
    val point get() = LatLon(lat, lon)
}

/** An outline being walked or drawn. [redraw] means [areaId] already exists and this adds a new version. */
@Serializable
data class AreaDraft(
    val areaId: String,
    val method: OutlineMethod,
    val redraw: Boolean = false,
    val points: List<DraftPoint> = emptyList(),
) {
    val line get() = points.map { it.point }
    val lengthM get() = Geo.lengthM(line)
    val areaM2 get() = Geo.areaM2(line)

    /** Adds a walked fix, or returns this unchanged when the fix is too rough or too close to the last point. */
    fun withFix(position: Position): AreaDraft {
        if (!usable(position)) return this
        val last = points.lastOrNull()
        if (last != null && Geo.distanceM(last.point, position.point) < MIN_STEP_M) return this
        return copy(points = points + DraftPoint(position.lat, position.lon, position.accuracyM))
    }

    fun withCorner(position: Position): AreaDraft? =
        if (usable(position)) copy(points = points + DraftPoint(position.lat, position.lon, position.accuracyM, corner = true)) else null

    fun withDrawnCorner(at: LatLon) = copy(points = points + DraftPoint(at.lat, at.lon, corner = true))

    fun undo() = copy(points = points.dropLast(1))

    /** Ends the outline, or says in plain words why it cannot be made yet. */
    fun close(): Closing {
        val outline = AreaWalk.outlineOf(this)
        if (outline.size < OUTLINE_MIN_POINTS) return Closing.Rejected("An outline needs at least 3 points.")
        if (AreaWalk.selfCrossing(outline)) return Closing.Rejected("The outline crosses itself. Undo or redraw it.")
        val accuracy = points.mapNotNull { it.accuracyM }.maxOrNull()
        val gap = Geo.distanceM(points.last().point, points.first().point)
        val warning = if (method == OutlineMethod.WALKED && gap > OUTLINE_CLOSE_WARN_M) {
            "The end is ${gap.toInt()} m from the start. Walk back to the start, or close it anyway."
        } else null
        return Closing.Ready(outline, accuracy, warning)
    }

    companion object {
        fun usable(position: Position) = position.accuracyM <= OUTLINE_MAX_ACCURACY_M
    }
}

sealed interface Closing {
    data class Rejected(val message: String) : Closing
    data class Ready(val outline: List<LatLon>, val accuracyM: Float?, val warning: String?) : Closing
}

object AreaWalk {
    /** Corners are kept exactly; walked stretches between them are simplified. */
    fun outlineOf(draft: AreaDraft): List<LatLon> {
        val points = draft.points
        if (draft.method == OutlineMethod.DRAWN) return dropClosingDuplicate(points.map { it.point })
        if (points.size < 2) return points.map { it.point }
        val anchors = (listOf(0) + points.indices.filter { points[it].corner } + listOf(points.lastIndex)).distinct()
        val line = anchors.zipWithNext().flatMap { (from, to) ->
            Geo.simplify(points.subList(from, to + 1).map { it.point }, OUTLINE_SIMPLIFY_M).dropLast(1)
        } + points.last().point
        return dropClosingDuplicate(line)
    }

    private fun dropClosingDuplicate(line: List<LatLon>) =
        if (line.size > 1 && Geo.distanceM(line.first(), line.last()) < MIN_STEP_M) line.dropLast(1) else line

    /** True when any two edges of the closed ring cross, other than neighbours meeting at their shared corner. */
    fun selfCrossing(outline: List<LatLon>): Boolean {
        if (outline.size < 4) return false
        val origin = outline.first()
        val local = outline.map { Geo.toLocal(origin, it) }
        val n = local.size
        for (i in 0 until n) {
            for (j in i + 2 until n) {
                if (i == 0 && j == n - 1) continue
                if (segmentsCross(local[i], local[(i + 1) % n], local[j], local[(j + 1) % n])) return true
            }
        }
        return false
    }

    private fun segmentsCross(a: Pair<Double, Double>, b: Pair<Double, Double>, c: Pair<Double, Double>, d: Pair<Double, Double>): Boolean {
        val d1 = turn(c, d, a)
        val d2 = turn(c, d, b)
        val d3 = turn(a, b, c)
        val d4 = turn(a, b, d)
        return d1 * d2 < 0 && d3 * d4 < 0
    }

    private fun turn(o: Pair<Double, Double>, a: Pair<Double, Double>, b: Pair<Double, Double>) =
        (a.first - o.first) * (b.second - o.second) - (a.second - o.second) * (b.first - o.first)
}

/** The draft on disk, so a walked outline survives the app being killed. Written whole and renamed into place. */
class DraftFile(dir: File) {
    private val file = File(dir, "area-draft.json")
    private val temp = File(dir, "area-draft.json.tmp")
    private val json = Json { ignoreUnknownKeys = true }

    fun save(draft: AreaDraft) {
        FileOutputStream(temp).use { out ->
            out.write(json.encodeToString(AreaDraft.serializer(), draft).toByteArray())
            out.fd.sync()
        }
        if (!temp.renameTo(file)) error("Could not save the outline draft")
    }

    /** Null when there is no draft or it cannot be read. */
    fun load(): AreaDraft? = runCatching {
        if (!file.exists()) null else json.decodeFromString(AreaDraft.serializer(), file.readText())
    }.getOrNull()

    /** The draft is a working copy; the outline itself is in the store once it is closed. */
    fun clear() {
        file.delete()
        temp.delete()
    }
}
