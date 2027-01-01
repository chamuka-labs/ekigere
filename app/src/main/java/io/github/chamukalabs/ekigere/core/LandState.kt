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
)

data class OutlineVersion(
    val version: Int,
    val atMs: Long,
    val method: OutlineMethod,
    val outline: List<LatLon>,
    val accuracyM: Float?,
) {
    val areaM2 get() = Geo.areaM2(outline)
}

data class Area(
    val id: String,
    val name: String,
    val status: AreaStatus,
    val note: String,
    val versions: List<OutlineVersion>,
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
                )),
            )
            is Event.Annotated -> copy(
                observations = observations.change(e.observationId) { it.copy(note = e.note, tags = e.tags) },
            )
            is Event.ObservationRemoved -> copy(observations = observations - e.observationId)
            is Event.AreaOutlined -> copy(areas = areas + (e.areaId to outlined(e, atMs)))
            is Event.AreaDescribed -> copy(
                areas = areas.change(e.areaId) { it.copy(name = e.name, status = e.status, note = e.note) },
            )
            is Event.AreaRemoved -> copy(areas = areas - e.areaId)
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
        val version = OutlineVersion((existing?.versions?.size ?: 0) + 1, atMs, e.method, e.outline, e.accuracyM)
        return existing?.copy(versions = existing.versions + version)
            ?: Area(e.areaId, "Area ${areas.size + 1}", AreaStatus.IDEA, "", listOf(version))
    }

    companion object {
        fun of(events: Iterable<Recorded>) = events.fold(LandState()) { state, event -> state.apply(event) }
    }
}

private fun <V> Map<String, V>.change(key: String, edit: (V) -> V): Map<String, V> =
    this[key]?.let { this + (key to edit(it)) } ?: this
