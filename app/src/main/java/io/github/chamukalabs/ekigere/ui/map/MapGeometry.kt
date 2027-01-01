package io.github.chamukalabs.ekigere.ui.map

import io.github.chamukalabs.ekigere.core.LatLon
import io.github.chamukalabs.ekigere.core.TrackPoint
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Points further apart in time than this are not joined: the recorder was off in between. */
const val TRACK_GAP_MS = 30_000L

/** Rougher points are kept in the store but not drawn. */
const val TRACK_MAX_ACCURACY_M = 30f

private const val CIRCLE_STEPS = 48
private const val METRES_PER_DEGREE_LAT = 111_195.0

const val EMPTY_COLLECTION = """{"type":"FeatureCollection","features":[]}"""

object MapGeometry {
    /** The drawable runs of a track: rough points dropped, broken where the recorder paused. */
    fun trackRuns(points: List<TrackPoint>): List<List<LatLon>> {
        val runs = mutableListOf<MutableList<LatLon>>()
        var lastTime = Long.MIN_VALUE
        for (p in points) {
            if (p.position.accuracyM > TRACK_MAX_ACCURACY_M) continue
            if (runs.isEmpty() || p.timeMs - lastTime > TRACK_GAP_MS) runs += mutableListOf<LatLon>()
            runs.last() += p.position.point
            lastTime = p.timeMs
        }
        return runs.filter { it.size >= 2 }
    }

    /** A ring of [radiusM] around [center], good enough for the few metres of a GPS circle. */
    fun circle(center: LatLon, radiusM: Double): List<LatLon> {
        val dLat = radiusM / METRES_PER_DEGREE_LAT
        val dLon = dLat / cos(Math.toRadians(center.lat)).coerceAtLeast(1e-6)
        return (0..CIRCLE_STEPS).map { i ->
            val angle = 2 * PI * i / CIRCLE_STEPS
            LatLon(center.lat + dLat * sin(angle), center.lon + dLon * cos(angle))
        }
    }

    fun collection(features: List<String>) = """{"type":"FeatureCollection","features":[${features.joinToString(",")}]}"""

    fun feature(geometry: String, properties: Map<String, String> = emptyMap()): String {
        val props = properties.entries.joinToString(",") { (k, v) -> "${quote(k)}:${quote(v)}" }
        return """{"type":"Feature","geometry":$geometry,"properties":{$props}}"""
    }

    fun point(p: LatLon) = """{"type":"Point","coordinates":${coord(p)}}"""

    fun lineString(line: List<LatLon>) = """{"type":"LineString","coordinates":${coords(line)}}"""

    fun multiLine(lines: List<List<LatLon>>) =
        """{"type":"MultiLineString","coordinates":[${lines.joinToString(",") { coords(it) }}]}"""

    /** Closes the ring itself, as GeoJSON wants the first point repeated at the end. */
    fun polygon(ring: List<LatLon>): String {
        val closed = if (ring.first() == ring.last()) ring else ring + ring.first()
        return """{"type":"Polygon","coordinates":[${coords(closed)}]}"""
    }

    fun runsCollection(runs: List<List<LatLon>>) =
        if (runs.isEmpty()) EMPTY_COLLECTION else collection(listOf(feature(multiLine(runs))))

    private fun coords(line: List<LatLon>) = line.joinToString(",", "[", "]") { coord(it) }

    private fun coord(p: LatLon) = "[${p.lon},${p.lat}]"

    fun quote(s: String): String {
        val out = StringBuilder("\"")
        for (c in s) {
            when {
                c == '"' -> out.append("\\\"")
                c == '\\' -> out.append("\\\\")
                c < ' ' -> out.append("\\u%04x".format(c.code))
                else -> out.append(c)
            }
        }
        return out.append('"').toString()
    }

    fun finite(p: LatLon) = p.lat.isFinite() && p.lon.isFinite() && p.lat in -90.0..90.0 && p.lon in -180.0..180.0
}
