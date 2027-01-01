package io.github.chamukalabs.ekigere.core

import kotlin.math.cos
import kotlin.math.sin

/** A photo this close outside the line still belongs to the area: GPS is no better than this. */
const val LINK_EDGE_M = 8.0

/** From further out it belongs only when the camera points at the area within this distance. */
const val LINK_FACING_M = 40.0

enum class LinkReason(val label: String) {
    CHOSEN("you chose it"),
    INSIDE("taken inside it"),
    NEAR("taken at its edge"),
    FACING("the camera faced it"),
}

data class AreaLink(val area: Area, val reason: LinkReason)

/** The area an observation belongs to. Worked out each time and never stored, so a better outline corrects old photos too. */
fun LandState.areaOf(observation: Observation): AreaLink? {
    if (observation.id in chosenAreas) {
        return chosenAreas[observation.id]?.let(areas::get)?.let { AreaLink(it, LinkReason.CHOSEN) }
    }
    photoSets[observation.photoSetId]?.areaId?.let(areas::get)?.let { return AreaLink(it, LinkReason.CHOSEN) }
    val at = observation.position?.takeIf { it.accuracyM <= EVIDENCE_ACCURACY_M }?.point ?: return null
    // The smallest one first: a shed inside a field is the better answer.
    val candidates = areas.values.filter { it.current.outline.size >= OUTLINE_MIN_POINTS }.sortedBy { it.current.areaM2 }
    candidates.firstOrNull { inside(it.current.outline, at) }?.let { return AreaLink(it, LinkReason.INSIDE) }
    val nearest = candidates.minByOrNull { edgeDistanceM(it.current.outline, at) } ?: return null
    if (edgeDistanceM(nearest.current.outline, at) <= LINK_EDGE_M) return AreaLink(nearest, LinkReason.NEAR)
    val heading = observation.headingDeg?.takeIf { observation.headingQuality != HeadingQuality.UNSURE } ?: return null
    val seen = candidates.mapNotNull { area -> facingDistanceM(area.current.outline, at, heading)?.let { area to it } }.minByOrNull { it.second }
    return seen?.let { AreaLink(it.first, LinkReason.FACING) }
}

fun LandState.observationsIn(areaId: String): List<Observation> =
    observations.values.filter { areaOf(it)?.area?.id == areaId }.sortedBy { it.atMs }

fun LandState.measurementsOf(areaId: String): List<Measurement> =
    measurements.values.filter { it.areaId == areaId || photoSets[it.photoSetId]?.areaId == areaId }.sortedBy { it.atMs }

fun edgeDistanceM(outline: List<LatLon>, at: LatLon): Double =
    outline.indices.minOf { i -> Geo.distanceToSegmentM(at, outline[i], outline[(i + 1) % outline.size]) }

/** Metres along the camera's line to the outline, or null when it misses it or meets it beyond [LINK_FACING_M]. */
private fun facingDistanceM(outline: List<LatLon>, at: LatLon, headingDeg: Float): Double? {
    val angle = Math.toRadians(headingDeg.toDouble())
    val east = sin(angle)
    val north = cos(angle)
    val local = outline.map { Geo.toLocal(at, it) }
    return local.indices.mapNotNull { i ->
        val (x1, y1) = local[i]
        val (x2, y2) = local[(i + 1) % local.size]
        val dx = x2 - x1
        val dy = y2 - y1
        val cross = east * dy - north * dx
        if (cross == 0.0) return@mapNotNull null
        val along = (x1 * dy - y1 * dx) / cross
        val edge = (x1 * north - y1 * east) / cross
        along.takeIf { it in 0.0..LINK_FACING_M && edge in 0.0..1.0 }
    }.minOrNull()
}
