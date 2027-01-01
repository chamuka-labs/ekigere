package io.github.chamukalabs.ekigere.export

import io.github.chamukalabs.ekigere.core.Area
import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.LandState
import io.github.chamukalabs.ekigere.core.LatLon
import io.github.chamukalabs.ekigere.core.MeasureMethod
import io.github.chamukalabs.ekigere.core.Observation
import io.github.chamukalabs.ekigere.core.ObservationKind
import io.github.chamukalabs.ekigere.core.OutlineMethod
import io.github.chamukalabs.ekigere.core.Position
import io.github.chamukalabs.ekigere.core.Recorded
import io.github.chamukalabs.ekigere.core.areaOf
import java.util.UUID

private const val US_PER_MS = 1000L

/** Six decimals is a tenth of a metre, and the smallest number that needs no exponent. */
private const val EKIFO_COORD_PLACES = 6
private const val ASSERTION_HASH_CHARS = 24
private const val SPACE = "physical.space"
private const val ARTIFACT = "artifact.record"
/** Raise it when the same events are written differently: Ekifo refuses new content under an old revision. */
private const val WRITER_REVISION = 1L
private const val REVISIONS_PER_EVENT = 1000L
private const val RANDOM_BITS = 0x0FFFL
private const val VERSION_7 = 0x7000L
private const val VARIANT = Long.MIN_VALUE
private const val VARIANT_MASK = 0x3FFFFFFFFFFFFFFFL

/**
 * One batch of `ekifo.ingest.v0` records for Ekifo (github.com/chamuka-labs/ekifo): areas and markers are places,
 * photos and voice notes are records that refer to them. It lists everything, so Ekifo retracts what was removed here.
 * Ekifo has no agreed form for shapes yet: outlines go in as `geo.outline`, a GeoJSON polygon.
 */
internal class EkifoWriter(
    private val state: LandState,
    private val events: List<Recorded>,
    /** Stays the same for one device, and differs between devices. */
    sourceKey: String,
    exportedMs: Long,
) {
    private val source = "src:ekigere-$sourceKey"
    private val batch = mapOf("batch_id" to "export-$exportedMs-${events.lastOrNull()?.seq ?: 0}", "completeness" to "complete")
    private val lines = mutableListOf<String>()
    private val lastSeq = mutableMapOf<String, Long>()
    private val firstMs = mutableMapOf<String, Long>()
    private val lastMs = mutableMapOf<String, Long>()

    /** Links move when any outline or choice does, so they carry the newest of those. */
    private var linksSeq = 0L

    init {
        events.forEach(::note)
    }

    private class Fact(val unit: String?, val kind: String, val quality: String = "unrated")

    fun write(out: Appendable) {
        line("source.registered", "source/$source", 1, mapOf("registered_source_id" to source, "monitored" to false, "heartbeat_timeout_us" to null), mapOf("label" to "Ekigere"))
        state.areas.values.sortedBy { it.id }.forEach { entity(it.id, SPACE, "Area") }
        val observations = state.observations.values.sortedBy { it.id }
        observations.forEach { entity(it.id, if (it.kind == ObservationKind.MARKER) SPACE else ARTIFACT, it.kind.name.lowercase().replaceFirstChar(Char::uppercase)) }
        state.areas.values.sortedBy { it.id }.forEach(::area)
        observations.forEach(::observation)
        state.measurements.values.sortedBy { it.id }.forEach { m ->
            val areaId = m.areaId ?: state.photoSets[m.photoSetId]?.areaId
            if (areaId == null || areaId !in state.areas) return@forEach
            val sure = m.method == MeasureMethod.TAPE || m.method == MeasureMethod.LASER
            val value = mapOf("what" to m.what, "metres" to Plain(Fmt.decimal(m.metres, METRE_PLACES)), "method" to m.method.name.lowercase())
            fact(m.id, areaId, "measurement.m${Canonical.sha256(m.id).take(ASSERTION_HASH_CHARS)}", value, Fact("m", "observed", if (sure) "good" else "suspect"))
        }
        lines.forEach { out.append(it).append('\n') }
    }

    private fun note(recorded: Recorded) {
        val ids = when (val e = recorded.event) {
            is Event.Observed -> listOf(e.id)
            is Event.Annotated -> listOf(e.observationId)
            is Event.AreaOutlined -> listOf(e.areaId)
            is Event.AreaDescribed -> listOf(e.areaId)
            is Event.Measured -> listOf(e.id)
            is Event.AreaChosen -> listOf(e.observationId)
            else -> emptyList()
        }
        if (recorded.event is Event.AreaOutlined || recorded.event is Event.AreaRemoved || recorded.event is Event.AreaChosen) linksSeq = revision(recorded)
        for (id in ids) {
            firstMs.putIfAbsent(id, recorded.atMs)
            lastMs[id] = recorded.atMs
            lastSeq[id] = revision(recorded)
        }
    }

    private fun revision(recorded: Recorded) = recorded.seq * REVISIONS_PER_EVENT + WRITER_REVISION

    private fun area(area: Area) {
        val current = area.current
        fact(area.id, area.id, "place.name", area.name, Fact(null, "reported"))
        fact(area.id, area.id, "place.status", area.status.name.lowercase(), Fact(null, "reported"))
        area.project?.let { fact(area.id, area.id, "place.project", it.name.lowercase(), Fact(null, "reported")) }
        if (area.note.isNotBlank()) fact(area.id, area.id, "place.note", area.note, Fact(null, "reported"))
        val drawn = current.method == OutlineMethod.DRAWN
        // A drawn line is somebody's statement, not a reading.
        val shape = Fact(null, if (drawn) "reported" else "observed", if (drawn) "suspect" else "unrated")
        val ring = closedRing(current.outline) ?: return
        val polygon = mapOf("type" to "Polygon", "coordinates" to listOf(ring.map(::pair)))
        fact(area.id, area.id, "geo.outline", polygon, shape)
        fact(area.id, area.id, "geo.outline_method", current.method.name.lowercase(), Fact(null, "reported"))
        fact(area.id, area.id, "geo.area", Plain(Fmt.decimal(current.areaM2, 0)), Fact("m2", shape.kind, shape.quality))
        current.accuracyM?.let { fact(area.id, area.id, "geo.accuracy", Plain(Fmt.decimal(it.toDouble(), 1)), Fact("m", "reported")) }
    }

    private fun observation(o: Observation) {
        o.position?.let { fact(o.id, o.id, "geo.position", positionValue(it), Fact(null, "observed")) }
        o.headingDeg?.let { heading ->
            val value = mapOf("degrees" to Plain(Fmt.decimal(heading.toDouble(), 1)), "quality" to (o.headingQuality?.name?.lowercase() ?: "unknown"))
            fact(o.id, o.id, "geo.heading", value, Fact("deg", "observed"))
        }
        o.file?.let { fact(o.id, o.id, "artifact.path", "media/$it", Fact(null, "reported")) }
        o.marker?.let { fact(o.id, o.id, "place.marker", it.name.lowercase(), Fact(null, "reported")) }
        o.name?.let { fact(o.id, o.id, "place.name", it, Fact(null, "reported")) }
        if (o.note.isNotBlank()) fact(o.id, o.id, "note.text", o.note, Fact(null, "reported"))
        if (o.tags.isNotEmpty()) fact(o.id, o.id, "note.tags", o.tags.map { it.name.lowercase() }.sorted(), Fact(null, "reported"))
        val areaId = state.areaOf(o)?.area?.id ?: return
        if (o.kind == ObservationKind.MARKER) relation(o.id, areaId, "contains", o.id) else relation(o.id, o.id, "references", areaId)
    }

    private fun positionValue(p: Position) = buildMap {
        put("type", "Point")
        put("coordinates", pair(p.point))
        put("accuracy_m", Plain(Fmt.decimal(p.accuracyM.toDouble(), 1)))
        p.altitudeM?.let { put("altitude_m", Plain(Fmt.decimal(it, 1))) }
    }

    private fun pair(p: LatLon) = listOf(Plain(Fmt.decimal(p.lon, EKIFO_COORD_PLACES)), Plain(Fmt.decimal(p.lat, EKIFO_COORD_PLACES)))

    private fun entity(id: String, kind: String, label: String) =
        line("entity.created", "entity/$id", 1, mapOf("entity_id" to entityId(id), "kind" to kind), mapOf("name" to "$label ${id.take(8)}"))

    private fun fact(ownerId: String, entity: String, property: String, value: Any, fact: Fact) {
        val seq = lastSeq.getValue(ownerId)
        val key = "$property/$ownerId"
        val structure = assertion(key, seq, fact.kind, fact.quality, lastMs.getValue(ownerId)) +
            mapOf("entity_id" to entityId(entity), "property" to property, "unit" to fact.unit)
        val type = if (fact.kind == "observed") "observation.recorded" else "component.set"
        line(type, key, seq, structure, mapOf("value" to value))
    }

    private fun relation(observationId: String, subject: String, predicate: String, target: String) {
        val seq = maxOf(linksSeq, lastSeq.getValue(observationId))
        val key = "link/$observationId"
        val structure = assertion(key, seq, "reported", "unrated", lastMs.getValue(observationId)) +
            mapOf("subject_id" to entityId(subject), "predicate" to predicate, "object_id" to entityId(target))
        line("relation.added", key, seq, structure, emptyMap<String, Any>())
    }

    private fun assertion(key: String, rev: Long, kind: String, quality: String, atMs: Long) = mapOf(
        "assertion_id" to "as:ekigere-${Canonical.sha256("$source/$key").take(ASSERTION_HASH_CHARS)}-$rev",
        "epistemic_kind" to kind,
        "quality" to quality,
        "valid_from_us" to atMs * US_PER_MS,
        "derivation_inputs" to emptyList<String>(),
    )

    private fun line(type: String, key: String, rev: Long, structure: Map<String, Any?>, content: Map<String, Any?>) {
        val payload = mapOf("structure" to structure, "content" to content)
        lines += Canonical.text(
            mapOf(
                "schema" to "ekifo.ingest.v0", "event_type" to type, "source_id" to source, "record_key" to key, "record_rev" to rev,
                "record_part" to 0, "record_order" to lines.size, "content_hash" to Canonical.hash(payload), "batch" to batch, "payload" to payload,
            ),
        )
    }

    /** A version 7 UUID that is always the same for the same thing: its first time, then a hash of its id. */
    private fun entityId(id: String): String {
        val hash = Canonical.sha256("$source/$id")
        val time = firstMs.getValue(id) shl 16
        val low = hash.substring(0, 15).toLong(16)
        return UUID(time or VERSION_7 or (hash.substring(16, 19).toLong(16) and RANDOM_BITS), VARIANT or (low and VARIANT_MASK)).toString()
    }
}
