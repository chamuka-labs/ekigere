package io.github.chamukalabs.ekigere.export

import io.github.chamukalabs.ekigere.core.LandState
import io.github.chamukalabs.ekigere.core.MarkerType
import io.github.chamukalabs.ekigere.core.Observation
import io.github.chamukalabs.ekigere.core.ObservationKind
import io.github.chamukalabs.ekigere.core.TrackPoint

object GpxWriter {
    private const val EXTENSION_NS = "https://ekigere.invalid/gpx/1"

    /** Returns how many track points were written. */
    fun write(out: Appendable, state: LandState, track: (String) -> Iterable<TrackPoint>, creator: String): Int {
        out.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        out.append("<gpx version=\"1.1\" creator=\"${Xml.escape(creator)}\" xmlns=\"http://www.topografix.com/GPX/1/1\" ")
        out.append("xmlns:ekg=\"$EXTENSION_NS\">\n")
        state.observations.values
            .filter { it.kind == ObservationKind.MARKER && it.position != null }
            .forEach { writeWaypoint(out, it) }
        var points = 0
        for (walk in state.walks.values) {
            out.append("<trk><name>${Xml.escape("Walk " + Fmt.local(walk.startedMs))}</name>\n")
            for (segment in trackSegments(track(walk.id))) {
                out.append("<trkseg>\n")
                segment.forEach { writeTrackPoint(out, it) }
                out.append("</trkseg>\n")
                points += segment.size
            }
            out.append("</trk>\n")
        }
        out.append("</gpx>\n")
        return points
    }

    private fun writeWaypoint(out: Appendable, o: Observation) {
        val p = o.position ?: return
        out.append("<wpt lat=\"${Fmt.coord(p.lat)}\" lon=\"${Fmt.coord(p.lon)}\">")
        Fmt.decimalOrNull(p.altitudeM, METRE_PLACES)?.let { out.append("<ele>$it</ele>") }
        out.append("<time>${Fmt.utc(o.atMs)}</time>")
        val marker = o.marker ?: MarkerType.OTHER
        out.append("<name>${Xml.escape(o.name ?: marker.label)}</name>")
        val description = listOf(o.note, o.tags.joinToString(", ") { it.label }).filter { it.isNotEmpty() }.joinToString("\n")
        if (description.isNotEmpty()) out.append("<desc>${Xml.escape(description)}</desc>")
        out.append("<type>${marker.name.lowercase()}</type>")
        out.append("<extensions><ekg:accuracy>${Fmt.decimal(p.accuracyM.toDouble(), METRE_PLACES)}</ekg:accuracy></extensions>")
        out.append("</wpt>\n")
    }

    private fun writeTrackPoint(out: Appendable, point: TrackPoint) {
        val p = point.position
        out.append("<trkpt lat=\"${Fmt.coord(p.lat)}\" lon=\"${Fmt.coord(p.lon)}\">")
        Fmt.decimalOrNull(p.altitudeM, METRE_PLACES)?.let { out.append("<ele>$it</ele>") }
        out.append("<time>${Fmt.utc(point.timeMs)}</time>")
        out.append("<extensions><ekg:accuracy>${Fmt.decimal(p.accuracyM.toDouble(), METRE_PLACES)}</ekg:accuracy></extensions>")
        out.append("</trkpt>\n")
    }
}
