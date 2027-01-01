package io.github.chamukalabs.ekigere.export

import io.github.chamukalabs.ekigere.core.Area
import io.github.chamukalabs.ekigere.core.Geo
import io.github.chamukalabs.ekigere.core.LandState
import io.github.chamukalabs.ekigere.core.LatLon
import io.github.chamukalabs.ekigere.core.Observation
import io.github.chamukalabs.ekigere.core.OutlineMethod
import io.github.chamukalabs.ekigere.core.OutlineVersion
import io.github.chamukalabs.ekigere.core.Position
import io.github.chamukalabs.ekigere.core.Suggestion
import io.github.chamukalabs.ekigere.core.TrackPoint
import io.github.chamukalabs.ekigere.core.Verdict

internal const val SOURCE_PHONE_GPS = "phone_gps"
internal const val SOURCE_DRAWN = "drawn"
internal const val SOURCE_SURVEYED = "surveyed"
internal const val UNCONFIRMED_LABEL = "unconfirmed suggestion"

object GeoJsonWriter {
    /** Tracks, observations with a position, current area outlines and live suggestions. */
    fun writeLand(out: Appendable, state: LandState, track: (String) -> Iterable<TrackPoint>) {
        val features = FeatureStream(out)
        for (walk in state.walks.values) writeTrack(features, state, walk.id, track)
        state.observations.values.filter { it.position != null }.forEach { writeObservation(features, it) }
        state.areas.values.forEach { writeArea(features, it, it.current, versionsKept = false) }
        state.suggestions.values.forEach { writeSuggestion(features, it) }
        features.finish()
    }

    fun writeVersions(out: Appendable, state: LandState) {
        val features = FeatureStream(out)
        for (area in state.areas.values) {
            area.versions.forEach { writeArea(features, area, it, versionsKept = true) }
        }
        features.finish()
    }

    private fun writeTrack(features: FeatureStream, state: LandState, walkId: String, track: (String) -> Iterable<TrackPoint>) {
        val walk = state.walks.getValue(walkId)
        val lines = drawable(trackSegments(track(walkId)))
        if (lines.isEmpty()) return
        features.feature(
            geometry = {
                if (lines.size == 1) {
                    jsonObject {
                        text("type", "LineString")
                        raw("coordinates") { lineCoordinates(lines.single()) }
                    }
                } else {
                    jsonObject {
                        text("type", "MultiLineString")
                        raw("coordinates") {
                            append('[')
                            lines.forEachIndexed { i, line ->
                                if (i > 0) append(',')
                                lineCoordinates(line)
                            }
                            append(']')
                        }
                    }
                }
            },
            properties = {
                text("id", walk.id)
                text("kind", "track")
                text("time", Fmt.utc(walk.startedMs))
                text("end_time", walk.endedMs?.let(Fmt::utc))
                number("points", lines.sumOf { it.size }.toString())
                number("length_m", Fmt.decimal(lines.sumOf { Geo.lengthM(it.map { p -> p.position.point }) }, METRE_PLACES))
                text("source", SOURCE_PHONE_GPS)
            },
        )
    }

    private fun writeObservation(features: FeatureStream, o: Observation) {
        val p = o.position ?: return
        features.feature(
            geometry = { point(p) },
            properties = {
                text("id", o.id)
                text("kind", o.kind.name.lowercase())
                text("marker", o.marker?.name?.lowercase())
                text("name", o.name)
                positionProperties(p)
                number("heading_deg", Fmt.decimalOrNull(o.headingDeg, DEGREE_PLACES))
                text("time", Fmt.utc(o.atMs))
                text("note", o.note)
                strings("tags", o.tags.map { it.name.lowercase() })
                text("file", o.file?.let { "media/$it" })
                text("source", SOURCE_PHONE_GPS)
            },
        )
    }

    private fun writeArea(features: FeatureStream, area: Area, version: OutlineVersion, versionsKept: Boolean) {
        val ring = closedRing(version.outline) ?: return
        features.feature(
            geometry = {
                jsonObject {
                    text("type", "Polygon")
                    raw("coordinates") {
                        append("[[")
                        ring.forEachIndexed { i, p ->
                            if (i > 0) append(',')
                            coordinate(p.lon, p.lat, null)
                        }
                        append("]]")
                    }
                }
            },
            properties = {
                text("id", area.id)
                text("kind", if (versionsKept) "area_version" else "area")
                text("name", area.name)
                text("status", area.status.name.lowercase())
                text("project", area.project?.name?.lowercase())
                text("method", version.method.name.lowercase())
                whole("version", version.version.toLong())
                number("area_m2", Fmt.decimal(version.areaM2, AREA_PLACES))
                number("accuracy_m", Fmt.decimalOrNull(version.accuracyM, METRE_PLACES))
                text("time", Fmt.utc(version.atMs))
                text("note", area.note)
                text("source", sourceOf(version.method))
            },
        )
    }

    private fun sourceOf(method: OutlineMethod) = when (method) {
        OutlineMethod.DRAWN -> SOURCE_DRAWN
        OutlineMethod.SURVEYED -> SOURCE_SURVEYED
        OutlineMethod.WALKED -> SOURCE_PHONE_GPS
    }

    private fun writeSuggestion(features: FeatureStream, s: Suggestion) {
        val at = s.at ?: return
        val decision = s.decision
        if (decision?.verdict == Verdict.REJECTED) return
        val tag = decision?.correctedTag ?: s.tag
        features.feature(
            geometry = { point(at.lon, at.lat, null) },
            properties = {
                text("id", s.id)
                text("kind", "suggestion")
                text("status", if (decision == null) UNCONFIRMED_LABEL else decision.verdict.name.lowercase())
                text("note", decision?.correctedText ?: s.text)
                strings("tags", listOfNotNull(tag?.name?.lowercase()))
                number("confidence", Fmt.decimalOrNull(s.confidence, METRE_PLACES))
                text("suggestion_source", s.source.name.lowercase())
                text("model", s.model)
                strings("evidence", s.evidence)
                text("time", Fmt.utc(s.atMs))
            },
        )
    }

    private fun JsonFields.positionProperties(p: Position) {
        number("accuracy_m", Fmt.decimal(p.accuracyM.toDouble(), METRE_PLACES))
        whole("age_ms", p.ageMs)
    }

    private fun Appendable.point(p: Position) = point(p.lon, p.lat, p.altitudeM)

    private fun Appendable.point(lon: Double, lat: Double, altitude: Double?) = jsonObject {
        text("type", "Point")
        raw("coordinates") { coordinate(lon, lat, altitude) }
    }

    private fun Appendable.coordinate(lon: Double, lat: Double, altitude: Double?) {
        append('[').append(Fmt.coord(lon)).append(',').append(Fmt.coord(lat))
        Fmt.decimalOrNull(altitude, METRE_PLACES)?.let { append(',').append(it) }
        append(']')
    }

    private fun Appendable.lineCoordinates(line: List<TrackPoint>) {
        append('[')
        line.forEachIndexed { i, t ->
            if (i > 0) append(',')
            coordinate(t.position.lon, t.position.lat, t.position.altitudeM)
        }
        append(']')
    }
}

private class FeatureStream(private val out: Appendable) {
    private var count = 0

    init {
        out.append("{\"type\":\"FeatureCollection\",\"features\":[")
    }

    fun feature(geometry: Appendable.() -> Unit, properties: JsonFields.() -> Unit) {
        out.append(if (count++ == 0) "\n" else ",\n")
        out.jsonObject {
            text("type", "Feature")
            raw("geometry") { geometry() }
            raw("properties") { jsonObject(properties) }
        }
    }

    fun finish() {
        out.append("\n]}\n")
    }
}
