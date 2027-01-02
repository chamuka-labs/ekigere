package io.github.chamukalabs.ekigere.core

data class Walk(val id: String, val device: String, val startedMs: Long, val endedMs: Long? = null)

data class Observation(
    val id: String,
    val walkId: String?,
    val kind: ObservationKind,
    val atMs: Long,
    val position: Position?,
    val headingDeg: Float?,
    val file: String?,
    val marker: MarkerType?,
    val name: String?,
    val note: String = "",
    val tags: Set<LandTag> = emptySet(),
    val headingQuality: HeadingQuality? = null,
    val photoSetId: String? = null,
    val overlap: Float? = null,
) {
    /** Older records do not say, and count as good. */
    val headingIsGood get() = headingQuality == null || headingQuality == HeadingQuality.STEADY
}

data class Measurement(
    val id: String,
    val atMs: Long,
    val what: String,
    val metres: Double,
    val method: MeasureMethod,
    val areaId: String?,
    val photoSetId: String?,
    val uncertaintyM: Double? = null,
    val observer: String? = null,
)

data class PhotoSet(val id: String, val atMs: Long, val subject: String, val areaId: String?)

data class OutlineVersion(
    val version: Int,
    val atMs: Long,
    val method: OutlineMethod,
    val outline: List<LatLon>,
    val accuracyM: Float?,
    val fromWalkId: String? = null,
) {
    val areaM2 get() = Geo.areaM2(outline)
}

data class Area(
    val id: String,
    val name: String,
    val status: AreaStatus,
    val note: String,
    val versions: List<OutlineVersion>,
    val project: ProjectKind? = null,
    /** Checklist items the owner ticked. */
    val checked: Set<String> = emptySet(),
) {
    val current get() = versions.last()
}

data class Suggestion(
    val id: String,
    val atMs: Long,
    val source: SuggestionSource,
    val text: String,
    val tag: LandTag?,
    val confidence: Float?,
    val evidence: List<String>,
    val model: String,
    val at: LatLon?,
    val decision: Event.Decided? = null,
)

/** Everything known now, rebuilt by replaying the events in order. */
data class LandState(
    val walks: Map<String, Walk> = emptyMap(),
    val observations: Map<String, Observation> = emptyMap(),
    val areas: Map<String, Area> = emptyMap(),
    val suggestions: Map<String, Suggestion> = emptyMap(),
    val measurements: Map<String, Measurement> = emptyMap(),
    val photoSets: Map<String, PhotoSet> = emptyMap(),
    /** Observation id to the area the owner chose, or to null for none. */
    val chosenAreas: Map<String, String?> = emptyMap(),
) {
    val openWalk get() = walks.values.lastOrNull { it.endedMs == null }

    fun apply(recorded: Recorded): LandState {
        val atMs = recorded.atMs
        return when (val e = recorded.event) {
            is Event.WalkStarted -> copy(walks = walks + (e.walkId to Walk(e.walkId, e.device, atMs)))
            is Event.WalkEnded -> copy(walks = walks.change(e.walkId) { it.copy(endedMs = it.endedMs ?: atMs) })
            is Event.Observed -> copy(
                observations = observations + (e.id to Observation(
                    e.id, e.walkId, e.kind, atMs, e.position, e.headingDeg, e.file, e.marker, e.name,
                    headingQuality = e.headingQuality, photoSetId = e.photoSetId, overlap = e.overlap,
                )),
            )
            is Event.Annotated -> copy(
                observations = observations.change(e.observationId) { it.copy(note = e.note, tags = e.tags) },
            )
            is Event.ObservationRemoved -> copy(observations = observations - e.observationId)
            is Event.AreaOutlined -> copy(areas = areas + (e.areaId to outlined(e, atMs)))
            is Event.AreaDescribed -> copy(
                areas = areas.change(e.areaId) { it.copy(name = e.name, status = e.status, note = e.note, project = e.project ?: it.project) },
            )
            is Event.AreaRemoved -> copy(areas = areas - e.areaId)
            is Event.AreaChosen -> copy(chosenAreas = chosenAreas + (e.observationId to e.areaId))
            is Event.Checked -> copy(
                areas = areas.change(e.areaId) { it.copy(checked = if (e.done) it.checked + e.item else it.checked - e.item) },
            )
            is Event.Measured -> copy(
                measurements = measurements + (e.id to Measurement(e.id, atMs, e.what, e.metres, e.method, e.areaId, e.photoSetId, e.uncertaintyM, e.observer)),
            )
            is Event.MeasurementRemoved -> copy(measurements = measurements - e.measurementId)
            is Event.PhotoSetStarted -> copy(photoSets = photoSets + (e.id to PhotoSet(e.id, atMs, e.subject, e.areaId)))
            is Event.Suggested -> copy(
                suggestions = suggestions + (e.id to Suggestion(
                    e.id, atMs, e.source, e.text, e.tag, e.confidence, e.evidence, e.model, e.at,
                )),
            )
            is Event.Decided -> copy(suggestions = suggestions.change(e.suggestionId) { it.copy(decision = e) })
        }
    }

    private fun outlined(e: Event.AreaOutlined, atMs: Long): Area {
        val existing = areas[e.areaId]
        val version = OutlineVersion((existing?.versions?.size ?: 0) + 1, atMs, e.method, e.outline, e.accuracyM, e.fromWalkId)
        return existing?.copy(versions = existing.versions + version)
            ?: Area(e.areaId, "Area ${areas.size + 1}", AreaStatus.IDEA, "", listOf(version))
    }

    companion object {
        fun of(events: Iterable<Recorded>) = events.fold(LandState()) { state, event -> state.apply(event) }
    }
}

private fun <V> Map<String, V>.change(key: String, edit: (V) -> V): Map<String, V> =
    this[key]?.let { this + (key to edit(it)) } ?: this
