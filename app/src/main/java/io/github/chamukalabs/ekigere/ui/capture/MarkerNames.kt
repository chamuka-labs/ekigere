package io.github.chamukalabs.ekigere.ui.capture

import io.github.chamukalabs.ekigere.core.MarkerType
import io.github.chamukalabs.ekigere.core.Position

/** Default marker names: prefix plus the next free number, and PD01-C1 style for area corners. */
object MarkerNames {
    private val CORNER = Regex("""^PD(\d+)-C(\d+)$""")
    private const val MIN_ACCURACY_M = 0.5f

    fun next(type: MarkerType, existing: Collection<String>, newArea: Boolean = false): String {
        if (type == MarkerType.CORNER) return nextCorner(existing, newArea)
        val pattern = Regex("^${Regex.escape(type.prefix)}(\\d+)$")
        val highest = existing.mapNotNull { pattern.find(it)?.groupValues?.get(1)?.toIntOrNull() }.maxOrNull() ?: 0
        return "${type.prefix}${highest + 1}"
    }

    private fun nextCorner(existing: Collection<String>, newArea: Boolean): String {
        val corners = existing.mapNotNull { CORNER.find(it) }.map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
        val area = corners.maxOfOrNull { it.first } ?: 0
        if (area == 0 || newArea) return corner(area + 1, 1)
        val highestCorner = corners.filter { it.first == area }.maxOf { it.second }
        return corner(area, highestCorner + 1)
    }

    private fun corner(area: Int, corner: Int) = "PD%02d-C%d".format(area, corner)

    /**
     * Accuracy weighted mean of [fixes]. Its accuracy is the best single fix, not the statistical shrink,
     * because GPS errors a few seconds apart are strongly correlated.
     */
    fun average(fixes: List<Position>): Position? {
        if (fixes.isEmpty()) return null
        val weights = fixes.map { 1.0 / sqr(it.accuracyM.coerceAtLeast(MIN_ACCURACY_M).toDouble()) }
        val total = weights.sum()
        val lat = fixes.indices.sumOf { fixes[it].lat * weights[it] } / total
        val lon = fixes.indices.sumOf { fixes[it].lon * weights[it] } / total
        val altitudes = fixes.indices.filter { fixes[it].altitudeM != null }
        val altitude = if (altitudes.isEmpty()) null else {
            altitudes.sumOf { fixes[it].altitudeM!! * weights[it] } / altitudes.sumOf { weights[it] }
        }
        return Position(lat, lon, fixes.minOf { it.accuracyM }, altitude, ageMs = 0)
    }

    private fun sqr(x: Double) = x * x
}
