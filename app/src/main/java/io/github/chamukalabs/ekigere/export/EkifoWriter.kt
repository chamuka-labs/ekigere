package io.github.chamukalabs.ekigere.export

import io.github.chamukalabs.ekigere.core.Area
import io.github.chamukalabs.ekigere.core.AreaStatus
import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.LandState
import io.github.chamukalabs.ekigere.core.LatLon
import io.github.chamukalabs.ekigere.core.MeasureMethod
import io.github.chamukalabs.ekigere.core.Observation
import io.github.chamukalabs.ekigere.core.ObservationKind
import io.github.chamukalabs.ekigere.core.OutlineMethod
import io.github.chamukalabs.ekigere.core.PhotoSet
import io.github.chamukalabs.ekigere.core.Position
import io.github.chamukalabs.ekigere.core.Recorded
import io.github.chamukalabs.ekigere.core.Suggestion
import io.github.chamukalabs.ekigere.core.SuggestionSource
import io.github.chamukalabs.ekigere.core.Verdict
import io.github.chamukalabs.ekigere.core.areaOf
import java.util.UUID

private const val US_PER_MS = 1000L

/** Six decimals is a tenth of a metre, and the smallest number that needs no exponent. */
private const val EKIFO_COORD_PLACES = 6
private const val ASSERTION_HASH_CHARS = 24
private const val SPACE = "physical.space"
private const val ARTIFACT = "artifact.record"

/** Stands for the whole set of records on this device. */
private const val RECORDS = "records"
/** Raise it when the same events are written differently: Ekifo refuses new content under an old revision. */
private const val WRITER_REVISION = 2L
private const val REVISIONS_PER_EVENT = 1000L
private const val RANDOM_BITS = 0x0FFFL
private const val VERSION_7 = 0x7000L
private const val VARIANT = Long.MIN_VALUE
private const val VARIANT_MASK = 0x3FFFFFFFFFFFFFFFL

/**
 * One batch of `ekifo.ingest.v0` records for Ekifo (github.com/chamuka-labs/ekifo): areas and markers are places,
 * photos and voice notes are records that refer to them. It lists everything, so Ekifo retracts what was removed here.
 * Of what a model suggested, only what the owner accepted or corrected goes in.
 * An area marked Planned does not exist yet, so its outline and the links to it go as `intended`, which Ekifo keeps
 * out of what is there now. Idea is what every new area starts as, so it says nothing either way.
 * Ekifo has no agreed form for shapes yet: outlines go in as `geo.outline`, a GeoJSON polygon.
 */
internal class EkifoWriter(
    private val state: LandState,
    private val events: List<Recorded>,
    /** Stays the same for one device, and differs between devices. */
    sourceKey: String,
    exportedMs: Long,
    /** SHA-256 of each media file that was copied, by file name. */
    private val digests: Map<String, String> = emptyMap(),
) {
    private val source = "src:ekigere-$sourceKey"
    private val batch = mapOf("batch_id" to "export-$exportedMs-${events.lastOrNull()?.seq ?: 0}", "completeness" to "complete")
    private val lines = mutableListOf<String>()
    private val firstMs = mutableMapOf<String, Long>()

    /** When each part of a record last changed. A later note must not move the time of the GPS reading. */
    private val changes = mutableMapOf<Pair<String, Part>, Change>()

    /** Observation id to the transcript and photo tags the owner stood behind. */
    private val heard = mutableMapOf<String, Suggestion>()
    private val confirmedTags = mutableMapOf<String, MutableSet<String>>()

    /** Areas whose latest description says Planned. */
    private val planned = mutableSetOf<String>()

    /** Links move when any outline, choice or plan does, so they carry the newest of those. */
    private var linksSeq = 0L

    init {
        events.forEach(::note)
        state.suggestions.values.sortedBy { it.id }.forEach(::confirm)
    }

    private enum class Part { MADE, WORDS, HEARD, TAGGED, PLAN }

    private class Change(val rev: Long, val atMs: Long)

    private class Fact(val unit: String?, val kind: String, val quality: String = "unrated", val part: Part = Part.MADE)

    fun write(out: Appendable) {
        line("source.registered", "source/$source", 1, mapOf("registered_source_id" to source, "monitored" to false, "heartbeat_timeout_us" to null), mapOf("label" to "Ekigere"))
        state.areas.values.sortedBy { it.id }.forEach { entity(it.id, SPACE, "Area") }
        state.photoSets.values.sortedBy { it.id }.forEach { entity(it.id, ARTIFACT, "Photo set") }
        val observations = state.observations.values.sortedBy { it.id }
        observations.forEach { entity(it.id, if (it.kind == ObservationKind.MARKER) SPACE else ARTIFACT, it.kind.name.lowercase().replaceFirstChar(Char::uppercase)) }
        state.areas.values.sortedBy { it.id }.forEach(::area)
        observations.forEach(::observation)
        state.photoSets.values.sortedBy { it.id }.forEach(::photoSet)
        state.measurements.values.sortedBy { it.id }.forEach { m ->
            val owner = m.photoSetId?.takeIf { it in state.photoSets } ?: m.areaId?.takeIf { it in state.areas } ?: return@forEach
            val sure = m.method == MeasureMethod.TAPE || m.method == MeasureMethod.LASER
            val value = mapOf("what" to m.what, "metres" to Plain(Fmt.decimal(m.metres, METRE_PLACES)), "method" to m.method.name.lowercase())
            fact(m.id, owner, "measurement.m${Canonical.sha256(m.id).take(ASSERTION_HASH_CHARS)}", value, Fact("m", "observed", if (sure) "good" else "suspect"))
        }
        exportCount()
        lines.forEach { out.append(it).append('\n') }
    }

    private fun note(recorded: Recorded) {
        when (val e = recorded.event) {
            is Event.Observed -> changed(e.id, Part.MADE, recorded)
            is Event.Annotated -> changed(e.observationId, Part.WORDS, recorded)
            is Event.AreaOutlined -> changed(e.areaId, Part.MADE, recorded)
            is Event.AreaDescribed -> described(e, recorded)
            is Event.Measured -> changed(e.id, Part.MADE, recorded)
            is Event.PhotoSetStarted -> changed(e.id, Part.MADE, recorded)
            is Event.Decided -> decided(e, recorded)
            else -> Unit
        }
        if (recorded.event is Event.AreaOutlined || recorded.event is Event.AreaRemoved || recorded.event is Event.AreaChosen) linksSeq = revision(recorded)
    }

    /** Calling an area planned, or no longer so, changes what its outline and links claim. */
    private fun described(e: Event.AreaDescribed, recorded: Recorded) {
        changed(e.areaId, Part.WORDS, recorded)
        val isPlanned = e.status == AreaStatus.PLANNED
        if (isPlanned == (e.areaId in planned)) return
        if (isPlanned) planned.add(e.areaId) else planned.remove(e.areaId)
        changes[e.areaId to Part.PLAN] = Change(revision(recorded), recorded.atMs)
        linksSeq = revision(recorded)
    }

    /** The outline changes when it is drawn again and when the area starts or stops being a plan. */
    private fun shapeOf(id: String): Change {
        val made = changeOf(id, Part.MADE)
        val plan = changes[id to Part.PLAN]
        return if (plan != null && plan.rev > made.rev) plan else made
    }

    /** Any verdict counts as a change, so that taking an acceptance back is newer than giving it. */
    private fun decided(e: Event.Decided, recorded: Recorded) {
        val suggestion = state.suggestions[e.suggestionId] ?: return
        val part = when (suggestion.source) {
            SuggestionSource.TRANSCRIPT -> Part.HEARD
            SuggestionSource.PHOTO_TAG -> Part.TAGGED
            SuggestionSource.FLAG -> return
        }
        suggestion.evidence.forEach { changes[it to part] = Change(revision(recorded), recorded.atMs) }
    }

    private fun confirm(s: Suggestion) {
        val decision = s.decision?.takeIf { it.verdict != Verdict.REJECTED } ?: return
        when (s.source) {
            SuggestionSource.TRANSCRIPT -> s.evidence.forEach { heard[it] = s }
            SuggestionSource.PHOTO_TAG -> {
                val tag = (decision.correctedTag ?: s.tag ?: return).name.lowercase()
                s.evidence.forEach { confirmedTags.getOrPut(it) { mutableSetOf() }.add(tag) }
            }
            SuggestionSource.FLAG -> Unit
        }
    }

    private fun changed(id: String, part: Part, recorded: Recorded) {
        firstMs.putIfAbsent(id, recorded.atMs)
        changes[id to part] = Change(revision(recorded), recorded.atMs)
    }

    private fun changeOf(id: String, part: Part) = changes[id to part] ?: changes.getValue(id to Part.MADE)

    private fun photoSet(set: PhotoSet) {
        fact(set.id, set.id, "photo_set.subject", set.subject, Fact(null, "reported"))
        if (set.areaId in state.areas) relation(set.id, set.id, "references", set.areaId!!)
    }

    /** Grows with every event, so Ekifo sees that an export from before is old and does not drop newer records for it. */
    private fun exportCount() {
        val newest = events.lastOrNull() ?: return
        firstMs[RECORDS] = events.first().atMs
        changes[RECORDS to Part.MADE] = Change(revision(newest), newest.atMs)
        entity(RECORDS, ARTIFACT, "Ekigere")
        fact(RECORDS, RECORDS, "records.events", Plain(events.size.toString()), Fact(null, "reported"))
    }

    private fun revision(recorded: Recorded) = recorded.seq * REVISIONS_PER_EVENT + WRITER_REVISION

    private fun area(area: Area) {
        val current = area.current
        fact(area.id, area.id, "place.name", area.name, Fact(null, "reported", part = Part.WORDS))
        fact(area.id, area.id, "place.status", area.status.name.lowercase(), Fact(null, "reported", part = Part.WORDS))
        area.project?.let { fact(area.id, area.id, "place.project", it.name.lowercase(), Fact(null, "reported", part = Part.WORDS)) }
        if (area.note.isNotBlank()) fact(area.id, area.id, "place.note", area.note, Fact(null, "reported", part = Part.WORDS))
        val drawn = current.method == OutlineMethod.DRAWN
        // A drawn line is somebody's statement, not a reading.
        val kind = when {
            area.id in planned -> "intended"
            drawn -> "reported"
            else -> "observed"
        }
        val shape = Fact(null, kind, if (drawn) "suspect" else "unrated")
        val ring = closedRing(current.outline) ?: return
        val polygon = mapOf("type" to "Polygon", "coordinates" to listOf(ring.map(::pair)))
        val changed = shapeOf(area.id)
        fact(area.id, area.id, "geo.outline", polygon, shape, changed)
        fact(area.id, area.id, "geo.outline_method", current.method.name.lowercase(), Fact(null, "reported"))
        fact(area.id, area.id, "geo.area", Plain(Fmt.decimal(current.areaM2, 0)), Fact("m2", shape.kind, shape.quality), changed)
        current.accuracyM?.let { fact(area.id, area.id, "geo.accuracy", Plain(Fmt.decimal(it.toDouble(), 1)), Fact("m", "reported")) }
    }

    private fun observation(o: Observation) {
        o.position?.let { fact(o.id, o.id, "geo.position", positionValue(it), Fact(null, "observed")) }
        o.headingDeg?.let { heading ->
            val value = mapOf("degrees" to Plain(Fmt.decimal(heading.toDouble(), 1)), "quality" to (o.headingQuality?.name?.lowercase() ?: "unknown"))
            fact(o.id, o.id, "geo.heading", value, Fact("deg", "observed"))
        }
        o.file?.let { file ->
            fact(o.id, o.id, "artifact.path", "media/$file", Fact(null, "reported"))
            // Lets Ekifo tell whether the file it is later shown is the one that was exported.
            digests[file]?.let { fact(o.id, o.id, "artifact.sha256", it, Fact(null, "observed")) }
        }
        o.marker?.let { fact(o.id, o.id, "place.marker", it.name.lowercase(), Fact(null, "reported")) }
        o.name?.let { fact(o.id, o.id, "place.name", it, Fact(null, "reported")) }
        if (o.note.isNotBlank()) fact(o.id, o.id, "note.text", o.note, Fact(null, "reported", part = Part.WORDS))
        if (o.tags.isNotEmpty()) fact(o.id, o.id, "note.tags", o.tags.map { it.name.lowercase() }.sorted(), Fact(null, "reported", part = Part.WORDS))
        confirmed(o)
        o.photoSetId?.takeIf { it in state.photoSets }?.let { relation(o.id, o.id, "part_of", it) }
        val areaId = state.areaOf(o)?.area?.id ?: return
        if (o.kind == ObservationKind.MARKER) relation(o.id, areaId, "contains", o.id) else relation(o.id, o.id, "references", areaId)
    }

    /** The words are a model's reading that the owner checked, so they say which model and whether they were changed. */
    private fun confirmed(o: Observation) {
        heard[o.id]?.let { s ->
            val decision = s.decision!!
            val value = mapOf(
                "text" to (decision.correctedText ?: s.text),
                "model" to s.model,
                "verdict" to decision.verdict.name.lowercase(),
            )
            fact(o.id, o.id, "note.transcript", value, Fact(null, "reported", part = Part.HEARD))
        }
        confirmedTags[o.id]?.let { fact(o.id, o.id, "note.confirmed_tags", it.sorted(), Fact(null, "reported", part = Part.TAGGED)) }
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

    private fun fact(ownerId: String, entity: String, property: String, value: Any, fact: Fact, change: Change = changeOf(ownerId, fact.part)) {
        val key = "$property/$ownerId"
        val structure = assertion(key, change.rev, fact.kind, fact.quality, change.atMs) +
            mapOf("entity_id" to entityId(entity), "property" to property, "unit" to fact.unit)
        val type = if (fact.kind == "observed") "observation.recorded" else "component.set"
        line(type, key, change.rev, structure, mapOf("value" to value))
    }

    private fun relation(observationId: String, subject: String, predicate: String, target: String) {
        val made = changeOf(observationId, Part.MADE)
        val seq = maxOf(linksSeq, made.rev)
        val key = "link.$predicate/$observationId"
        val kind = if (subject in planned || target in planned) "intended" else "reported"
        val structure = assertion(key, seq, kind, "unrated", made.atMs) +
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
