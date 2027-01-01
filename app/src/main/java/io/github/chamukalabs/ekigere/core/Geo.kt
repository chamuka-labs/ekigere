package io.github.chamukalabs.ekigere.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

object Geo {
    private const val EARTH_RADIUS_M = 6_371_008.8
    const val SQUARE_METRES_PER_ACRE = 4046.8564224
    private const val METRES_PER_DEGREE = EARTH_RADIUS_M * PI / 180

    fun distanceM(a: LatLon, b: LatLon): Double {
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val h = sin(dLat / 2).pow(2) + cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLon / 2).pow(2)
        return 2 * EARTH_RADIUS_M * asin(sqrt(h.coerceAtMost(1.0)))
    }

    fun lengthM(line: List<LatLon>): Double = line.zipWithNext(::distanceM).sum()

    /** Flat-earth shoelace around the first point: exact enough for a farm, wrong for a country. */
    fun areaM2(outline: List<LatLon>): Double {
        if (outline.size < 3) return 0.0
        val local = outline.map { toLocal(outline.first(), it) }
        val twice = local.indices.sumOf { i ->
            val (x1, y1) = local[i]
            val (x2, y2) = local[(i + 1) % local.size]
            x1 * y2 - x2 * y1
        }
        return abs(twice) / 2
    }

    /** Metres east and north of [origin]. */
    fun toLocal(origin: LatLon, p: LatLon): Pair<Double, Double> = Pair(
        (p.lon - origin.lon) * METRES_PER_DEGREE * cos(Math.toRadians(origin.lat)),
        (p.lat - origin.lat) * METRES_PER_DEGREE,
    )

    /** Drops points closer than [toleranceM] to the straight line between their neighbours (Douglas-Peucker). */
    fun simplify(line: List<LatLon>, toleranceM: Double): List<LatLon> {
        if (line.size < 3) return line
        val first = line.first()
        val last = line.last()
        val offsets = line.subList(1, line.size - 1).map { distanceToSegmentM(it, first, last) }
        val worst = offsets.indices.maxBy { offsets[it] }
        if (offsets[worst] <= toleranceM) return listOf(first, last)
        val split = worst + 1
        return simplify(line.subList(0, split + 1), toleranceM).dropLast(1) +
            simplify(line.subList(split, line.size), toleranceM)
    }

    fun distanceToSegmentM(p: LatLon, a: LatLon, b: LatLon): Double {
        val (bx, by) = toLocal(a, b)
        val (px, py) = toLocal(a, p)
        val lengthSquared = bx * bx + by * by
        val t = if (lengthSquared == 0.0) 0.0 else ((px * bx + py * by) / lengthSquared).coerceIn(0.0, 1.0)
        return sqrt((px - t * bx).pow(2) + (py - t * by).pow(2))
    }

    fun centroid(points: List<LatLon>) = LatLon(points.map { it.lat }.average(), points.map { it.lon }.average())
}
