package io.github.chamukalabs.ekigere.restore

import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.LandState
import io.github.chamukalabs.ekigere.core.Recorded

/** How an export stands against the records on this device. Worked out from the records themselves, never from clocks. */
enum class Standing {
    /** This device has no records. */
    EMPTY_HERE,
    SAME,
    /** This device has everything in the export, and more. */
    EXPORT_OLDER,
    /** The export has everything on this device, and more. */
    EXPORT_NEWER,
    /** Each has records the other lacks. */
    BOTH_CHANGED,
    /** Nothing in common. */
    UNRELATED,
}

data class Comparison(
    val standing: Standing,
    val onlyInExport: Int,
    val onlyHere: Int,
    /** Names of items that were changed on both sides since they last agreed. */
    val changedInBoth: List<String>,
    /** Names of items changed here that the export does not have. */
    val changedHere: List<String>,
)

private fun List<Recorded>.without(other: List<Recorded>): List<Recorded> {
    val counts = HashMap<Pair<Long, Event>, Int>()
    other.forEach { counts.merge(it.atMs to it.event, 1, Int::plus) }
    return filter { r ->
        val key = r.atMs to r.event
        val left = counts[key] ?: 0
        if (left > 0) counts[key] = left - 1
        left == 0
    }
}

/** What an event is about. */
private fun subjectOf(event: Event): String = when (event) {
    is Event.WalkStarted -> event.walkId
    is Event.WalkEnded -> event.walkId
    is Event.Observed -> event.id
    is Event.Annotated -> event.observationId
    is Event.ObservationRemoved -> event.observationId
    is Event.AreaOutlined -> event.areaId
    is Event.AreaDescribed -> event.areaId
    is Event.AreaRemoved -> event.areaId
    is Event.AreaChosen -> event.observationId
    is Event.Checked -> event.areaId
    is Event.Measured -> event.id
    is Event.MeasurementRemoved -> event.measurementId
    is Event.PhotoSetStarted -> event.id
    is Event.Suggested -> event.id
    is Event.Decided -> event.suggestionId
}

private fun nameOf(id: String, states: List<LandState>): String = states.firstNotNullOfOrNull { state ->
    state.areas[id]?.name
        ?: state.measurements[id]?.what
        ?: state.photoSets[id]?.subject
        ?: state.observations[id]?.let { it.name ?: "a ${it.kind.name.lowercase()}" }
        ?: state.suggestions[id]?.let { "a suggestion" }
        ?: state.walks[id]?.let { "a walk" }
} ?: "a removed item"

fun compare(export: List<Recorded>, here: List<Recorded>): Comparison {
    val onlyInExport = export.without(here)
    val onlyHere = here.without(export)
    val standing = when {
        here.isEmpty() -> Standing.EMPTY_HERE
        onlyInExport.isEmpty() && onlyHere.isEmpty() -> Standing.SAME
        onlyInExport.isEmpty() -> Standing.EXPORT_OLDER
        onlyHere.isEmpty() -> Standing.EXPORT_NEWER
        onlyHere.size == here.size -> Standing.UNRELATED
        else -> Standing.BOTH_CHANGED
    }
    val states = listOf(LandState.of(here), LandState.of(export))
    val hereSubjects = onlyHere.mapTo(LinkedHashSet()) { subjectOf(it.event) }
    val both = onlyInExport.mapTo(HashSet()) { subjectOf(it.event) }.let { theirs -> hereSubjects.filter { it in theirs } }
    return Comparison(standing, onlyInExport.size, onlyHere.size, both.map { nameOf(it, states) }, hereSubjects.map { nameOf(it, states) })
}
