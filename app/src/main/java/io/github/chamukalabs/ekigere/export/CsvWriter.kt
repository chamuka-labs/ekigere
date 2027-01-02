package io.github.chamukalabs.ekigere.export

import io.github.chamukalabs.ekigere.core.LandState
import io.github.chamukalabs.ekigere.core.SIDES
import io.github.chamukalabs.ekigere.core.TrackPoint
import io.github.chamukalabs.ekigere.core.areaOf
import io.github.chamukalabs.ekigere.core.reviewOf

object CsvWriter {
    private val OBSERVATION_HEADER = listOf(
        "id", "walk_id", "kind", "marker", "name", "time_utc", "time_local", "has_position", "lat", "lon",
        "accuracy_m", "age_ms", "altitude_m", "heading_deg", "file", "note", "tags",
        "heading_quality", "area", "area_reason", "photo_set_id", "overlap",
    )
    private val TRACK_HEADER = listOf(
        "walk_id", "segment", "time_utc", "time_local", "lat", "lon", "accuracy_m", "altitude_m", "age_ms", "speed_mps",
    )

    /** Returns the number of observations written, including those without a position. */
    fun writeObservations(out: Appendable, state: LandState): Int {
        Csv.row(out, OBSERVATION_HEADER)
        for (o in state.observations.values) {
            val p = o.position
            val link = state.areaOf(o)
            Csv.row(
                out,
                listOf(
                    Csv.cell(o.id),
                    Csv.cell(o.walkId.orEmpty()),
                    o.kind.name.lowercase(),
                    o.marker?.name?.lowercase().orEmpty(),
                    Csv.userCell(o.name.orEmpty()),
                    Fmt.utc(o.atMs),
                    Fmt.local(o.atMs),
                    if (p == null) "false" else "true",
                    p?.let { Fmt.coord(it.lat) }.orEmpty(),
                    p?.let { Fmt.coord(it.lon) }.orEmpty(),
                    p?.let { Fmt.decimal(it.accuracyM.toDouble(), METRE_PLACES) }.orEmpty(),
                    p?.ageMs?.toString().orEmpty(),
                    Fmt.decimalOrNull(p?.altitudeM, METRE_PLACES).orEmpty(),
                    Fmt.decimalOrNull(o.headingDeg, DEGREE_PLACES).orEmpty(),
                    Csv.cell(o.file?.let { "media/$it" }.orEmpty()),
                    Csv.userCell(o.note),
                    Csv.userCell(o.tags.joinToString(";") { it.name.lowercase() }),
                    o.headingQuality?.name?.lowercase().orEmpty(),
                    Csv.userCell(link?.area?.name.orEmpty()),
                    link?.reason?.name?.lowercase().orEmpty(),
                    Csv.cell(o.photoSetId.orEmpty()),
                    Fmt.decimalOrNull(o.overlap, METRE_PLACES).orEmpty(),
                ),
            )
        }
        return state.observations.size
    }

    fun writeMeasurements(out: Appendable, state: LandState) {
        Csv.row(out, listOf("id", "time_utc", "what", "metres", "method", "area", "photo_set_id", "uncertainty_m", "observer"))
        for (m in state.measurements.values) {
            val area = state.areas[m.areaId ?: state.photoSets[m.photoSetId]?.areaId]
            val cells = listOf(
                Csv.cell(m.id), Fmt.utc(m.atMs), Csv.userCell(m.what), Fmt.decimal(m.metres, METRE_PLACES), m.method.name.lowercase(),
                Csv.userCell(area?.name.orEmpty()), Csv.cell(m.photoSetId.orEmpty()),
                Fmt.decimalOrNull(m.uncertaintyM, METRE_PLACES).orEmpty(), Csv.userCell(m.observer.orEmpty()),
            )
            Csv.row(out, cells)
        }
    }

    /** One row per set; observations.csv says which photo is in which. */
    fun writePhotoSets(out: Appendable, state: LandState) {
        Csv.row(out, listOf("id", "time_utc", "subject", "area", "photos", "weak_links", "sides_of_$SIDES"))
        for (set in state.photoSets.values) {
            val review = state.reviewOf(set.id)
            val cells = listOf(
                Csv.cell(set.id), Fmt.utc(set.atMs), Csv.userCell(set.subject), Csv.userCell(state.areas[set.areaId]?.name.orEmpty()),
                review.photos.toString(), review.weakLinks.toString(), review.sides.toString(),
            )
            Csv.row(out, cells)
        }
    }

    /** Returns the number of track points written. */
    fun writeTrack(out: Appendable, state: LandState, track: (String) -> Iterable<TrackPoint>): Int {
        Csv.row(out, TRACK_HEADER)
        var points = 0
        for (walk in state.walks.values) {
            trackSegments(track(walk.id)).forEachIndexed { index, segment ->
                segment.forEach { Csv.row(out, trackRow(walk.id, index + 1, it)) }
                points += segment.size
            }
        }
        return points
    }

    private fun trackRow(walkId: String, segment: Int, t: TrackPoint): List<String> {
        val p = t.position
        return listOf(
            Csv.cell(walkId),
            segment.toString(),
            Fmt.utc(t.timeMs),
            Fmt.local(t.timeMs),
            Fmt.coord(p.lat),
            Fmt.coord(p.lon),
            Fmt.decimal(p.accuracyM.toDouble(), METRE_PLACES),
            Fmt.decimalOrNull(p.altitudeM, METRE_PLACES).orEmpty(),
            p.ageMs.toString(),
            Fmt.decimalOrNull(t.speedMps, METRE_PLACES).orEmpty(),
        )
    }
}
