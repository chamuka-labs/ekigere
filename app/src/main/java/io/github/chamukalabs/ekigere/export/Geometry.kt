package io.github.chamukalabs.ekigere.export

import io.github.chamukalabs.ekigere.core.Geo
import io.github.chamukalabs.ekigere.core.LatLon
import io.github.chamukalabs.ekigere.core.TrackPoint

private const val SEGMENT_GAP_MS = 30_000L
private const val MIN_RING_POINTS = 3
private const val MIN_LINE_POINTS = 2

/** A new piece starts wherever two fixes are more than 30 seconds apart, so a tunnel or a pause is never drawn as a straight line. */
internal fun trackSegments(points: Iterable<TrackPoint>): Sequence<List<TrackPoint>> = sequence {
    var current = ArrayList<TrackPoint>()
    for (point in points) {
        if (current.isNotEmpty() && point.timeMs - current.last().timeMs > SEGMENT_GAP_MS) {
            yield(current)
            current = ArrayList()
        }
        current.add(point)
    }
    if (current.isNotEmpty()) yield(current)
}

internal fun drawable(segments: Sequence<List<TrackPoint>>): List<List<TrackPoint>> =
    segments.filter { it.size >= MIN_LINE_POINTS }.toList()

/** Closed, counter-clockwise ring (RFC 7946), or null when the outline has fewer than three distinct corners. */
internal fun closedRing(outline: List<LatLon>): List<LatLon>? {
    val open = if (outline.size > 1 && outline.first() == outline.last()) outline.dropLast(1) else outline
    if (open.size < MIN_RING_POINTS) return null
    val local = open.map { Geo.toLocal(open.first(), it) }
    val twiceArea = local.indices.sumOf { i ->
        val (x1, y1) = local[i]
        val (x2, y2) = local[(i + 1) % local.size]
        x1 * y2 - x2 * y1
    }
    val counterClockwise = if (twiceArea < 0) open.reversed() else open
    return counterClockwise + counterClockwise.first()
}
