package io.github.chamukalabs.ekigere.export

import io.github.chamukalabs.ekigere.core.LandState
import io.github.chamukalabs.ekigere.core.MarkerType
import io.github.chamukalabs.ekigere.core.Observation
import io.github.chamukalabs.ekigere.core.ObservationKind
import io.github.chamukalabs.ekigere.core.Area
import io.github.chamukalabs.ekigere.core.Suggestion
import io.github.chamukalabs.ekigere.core.TrackPoint
import io.github.chamukalabs.ekigere.core.Verdict

object KmlWriter {
    private const val AVOID_STYLE = "avoid"
    // KML colours are aabbggrr: opaque red, the one colour the app reserves for AVOID.
    private const val AVOID_KML_COLOUR = "ff0000d5"

    fun write(out: Appendable, state: LandState, track: (String) -> Iterable<TrackPoint>) {
        out.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        out.append("<kml xmlns=\"http://www.opengis.net/kml/2.2\">\n<Document>\n<name>Ekigere</name>\n")
        out.append("<Style id=\"$AVOID_STYLE\"><IconStyle><color>$AVOID_KML_COLOUR</color></IconStyle></Style>\n")
        val located = state.observations.values.filter { it.position != null }
        val isAvoid = { o: Observation -> o.marker == MarkerType.AVOID }
        folder(out, "Avoid") { located.filter { it.kind == ObservationKind.MARKER && isAvoid(it) }.forEach { placemark(out, it) } }
        folder(out, "Walks") { state.walks.values.forEach { walkPlacemark(out, it.id, it.startedMs, track) } }
        folder(out, "Markers") {
            located.filter { it.kind == ObservationKind.MARKER && !isAvoid(it) }.forEach { placemark(out, it) }
        }
        folder(out, "Photos") { located.filter { it.kind == ObservationKind.PHOTO }.forEach { placemark(out, it) } }
        folder(out, "Voice notes") { located.filter { it.kind == ObservationKind.VOICE }.forEach { placemark(out, it) } }
        folder(out, "Areas") { state.areas.values.forEach { areaPlacemark(out, it) } }
        folder(out, "Suggestions") { state.suggestions.values.forEach { suggestionPlacemark(out, it) } }
        out.append("</Document>\n</kml>\n")
    }

    private fun folder(out: Appendable, name: String, body: () -> Unit) {
        out.append("<Folder><name>${Xml.escape(name)}</name>\n")
        body()
        out.append("</Folder>\n")
    }

    private fun placemark(out: Appendable, o: Observation) {
        val p = o.position ?: return
        val fallback = o.marker?.label ?: o.kind.name.lowercase().replaceFirstChar { it.uppercase() }
        val lines = buildList {
            if (o.note.isNotEmpty()) add(o.note)
            if (o.tags.isNotEmpty()) add("Tags: " + o.tags.joinToString(", ") { it.label })
            o.file?.let { add("File: media/$it") }
            add("Accuracy: ${Fmt.decimal(p.accuracyM.toDouble(), METRE_PLACES)} m")
        }
        out.append("<Placemark><name>${Xml.escape(o.name ?: fallback)}</name>")
        out.append("<description>${Xml.escape(lines.joinToString("\n"))}</description>")
        out.append("<TimeStamp><when>${Fmt.utc(o.atMs)}</when></TimeStamp>")
        if (o.marker == MarkerType.AVOID) out.append("<styleUrl>#$AVOID_STYLE</styleUrl>")
        out.append("<Point><coordinates>${coordinates(p.lon, p.lat, p.altitudeM)}</coordinates></Point></Placemark>\n")
    }

    private fun walkPlacemark(out: Appendable, walkId: String, startedMs: Long, track: (String) -> Iterable<TrackPoint>) {
        val lines = drawable(trackSegments(track(walkId)))
        if (lines.isEmpty()) return
        out.append("<Placemark><name>${Xml.escape("Walk " + Fmt.local(startedMs))}</name>")
        out.append("<TimeStamp><when>${Fmt.utc(startedMs)}</when></TimeStamp><MultiGeometry>")
        for (line in lines) {
            out.append("<LineString><coordinates>")
            out.append(line.joinToString(" ") { coordinates(it.position.lon, it.position.lat, it.position.altitudeM) })
            out.append("</coordinates></LineString>")
        }
        out.append("</MultiGeometry></Placemark>\n")
    }

    private fun areaPlacemark(out: Appendable, area: Area) {
        val version = area.current
        val ring = closedRing(version.outline) ?: return
        val description = listOf(
            "Status: ${area.status.label}",
            "Outline: ${version.method.label}, version ${version.version}",
            "Area: ${Fmt.decimal(version.areaM2, AREA_PLACES)} m2",
            area.note,
        ).filter { it.isNotEmpty() }.joinToString("\n")
        out.append("<Placemark><name>${Xml.escape(area.name)}</name>")
        out.append("<description>${Xml.escape(description)}</description>")
        out.append("<TimeStamp><when>${Fmt.utc(version.atMs)}</when></TimeStamp>")
        out.append("<Polygon><outerBoundaryIs><LinearRing><coordinates>")
        out.append(ring.joinToString(" ") { coordinates(it.lon, it.lat, null) })
        out.append("</coordinates></LinearRing></outerBoundaryIs></Polygon></Placemark>\n")
    }

    private fun suggestionPlacemark(out: Appendable, s: Suggestion) {
        val at = s.at ?: return
        val decision = s.decision
        if (decision?.verdict == Verdict.REJECTED) return
        val status = if (decision == null) UNCONFIRMED_LABEL else decision.verdict.name.lowercase()
        out.append("<Placemark><name>${Xml.escape(status.replaceFirstChar { it.uppercase() })}</name>")
        out.append("<description>${Xml.escape(decision?.correctedText ?: s.text)}</description>")
        out.append("<TimeStamp><when>${Fmt.utc(s.atMs)}</when></TimeStamp>")
        out.append("<Point><coordinates>${coordinates(at.lon, at.lat, null)}</coordinates></Point></Placemark>\n")
    }

    private fun coordinates(lon: Double, lat: Double, altitude: Double?): String =
        listOfNotNull(Fmt.coord(lon), Fmt.coord(lat), Fmt.decimalOrNull(altitude, METRE_PLACES)).joinToString(",")
}
