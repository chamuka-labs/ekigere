package io.github.chamukalabs.ekigere.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class LatLon(val lat: Double, val lon: Double)

/** A GPS reading. [ageMs] is how old the reading already was when it was stored, so a stale fix can never pass as current. */
@Serializable
data class Position(
    val lat: Double,
    val lon: Double,
    val accuracyM: Float,
    val altitudeM: Double? = null,
    val ageMs: Long = 0,
) {
    val point get() = LatLon(lat, lon)
}

@Serializable
enum class ObservationKind {
    @SerialName("photo") PHOTO,
    @SerialName("voice") VOICE,
    @SerialName("marker") MARKER,
}

/** [prefix] starts the default name of a marker, such as GATE-01. */
@Serializable
enum class MarkerType(val label: String, val prefix: String) {
    @SerialName("corner") CORNER("Area corner", "PD"),
    @SerialName("gate") GATE("Gate", "GATE"),
    @SerialName("water") WATER("Water", "WATER"),
    @SerialName("shed") SHED("Shed", "SHED"),
    @SerialName("road") ROAD("Road", "ROAD"),
    @SerialName("mark") MARK("Survey mark", "MARK"),
    @SerialName("avoid") AVOID("Avoid", "AVOID"),
    @SerialName("other") OTHER("Other", "PT"),
}

@Serializable
enum class LandTag(val label: String) {
    @SerialName("good_grass") GOOD_GRASS("Good grass"),
    @SerialName("thin_grass") THIN_GRASS("Thin grass"),
    @SerialName("bare_soil") BARE_SOIL("Bare soil"),
    @SerialName("bush") BUSH("Bush or weeds"),
    @SerialName("standing_water") STANDING_WATER("Standing water"),
    @SerialName("erosion") EROSION("Erosion"),
    @SerialName("fence") FENCE("Fence"),
    @SerialName("track") TRACK("Track"),
    @SerialName("structure") STRUCTURE("Structure"),
}

@Serializable
enum class OutlineMethod(val label: String) {
    @SerialName("walked") WALKED("Walked"),
    @SerialName("drawn") DRAWN("Drawn"),
    @SerialName("surveyed") SURVEYED("Surveyed"),
}

@Serializable
enum class AreaStatus(val label: String) {
    @SerialName("idea") IDEA("Idea"),
    @SerialName("planned") PLANNED("Planned"),
    @SerialName("built") BUILT("Built"),
}

@Serializable
enum class SuggestionSource {
    @SerialName("photo_tag") PHOTO_TAG,
    @SerialName("transcript") TRANSCRIPT,
    @SerialName("flag") FLAG,
}

@Serializable
enum class Verdict {
    @SerialName("accepted") ACCEPTED,
    @SerialName("corrected") CORRECTED,
    @SerialName("rejected") REJECTED,
}

/**
 * One thing that happened, stored once and never changed. A correction is another event.
 * The current state is [LandState], folded from the whole list.
 */
/** How far the direction of a photo can be trusted. */
@Serializable
enum class HeadingQuality(val label: String) {
    @SerialName("steady") STEADY("steady"),
    @SerialName("turning") TURNING("device was turning"),
    @SerialName("unsure") UNSURE("compass unsure"),
}

@Serializable
enum class MeasureMethod(val label: String) {
    @SerialName("tape") TAPE("Tape"),
    @SerialName("laser") LASER("Laser"),
    @SerialName("paced") PACED("Paced"),
    @SerialName("estimate") ESTIMATE("Estimate"),
}

@Serializable
enum class ProjectKind(val label: String) {
    @SerialName("farm") FARM("Farm"),
    @SerialName("building") BUILDING("Building"),
    @SerialName("home") HOME("Home"),
    @SerialName("garden") GARDEN("Garden"),
    @SerialName("other") OTHER("Other"),
}

@Serializable
sealed interface Event {
    @Serializable @SerialName("walk_started")
    data class WalkStarted(val walkId: String, val device: String) : Event

    @Serializable @SerialName("walk_ended")
    data class WalkEnded(val walkId: String) : Event

    /** [position] is null when there was no fresh fix; the photo or audio is still kept. */
    @Serializable @SerialName("observed")
    data class Observed(
        val id: String,
        val walkId: String?,
        val kind: ObservationKind,
        val position: Position?,
        val headingDeg: Float? = null,
        val file: String? = null,
        val marker: MarkerType? = null,
        val name: String? = null,
        /** Null on records made before this was kept. */
        val headingQuality: HeadingQuality? = null,
        /** The guided 3D set this photo belongs to. */
        val photoSetId: String? = null,
        /** Share of matching points with the photo before it in the set, 0 to 1. Null for the first one. */
        val overlap: Float? = null,
    ) : Event

    /** The owner's own words and tags for an observation. Each edit replaces the previous one in the folded state. */
    @Serializable @SerialName("annotated")
    data class Annotated(val observationId: String, val note: String, val tags: Set<LandTag>) : Event

    @Serializable @SerialName("observation_removed")
    data class ObservationRemoved(val observationId: String) : Event

    /** A new version of an outline. Versions are never overwritten. */
    @Serializable @SerialName("paddock_outlined")
    data class AreaOutlined(
        @SerialName("paddockId") val areaId: String,
        val method: OutlineMethod,
        val outline: List<LatLon>,
        /** Worst accuracy among the points used, for walked outlines. */
        val accuracyM: Float? = null,
        /** Set when the outline was made from a walk recorded earlier. */
        val fromWalkId: String? = null,
    ) : Event

    @Serializable @SerialName("paddock_described")
    data class AreaDescribed(
        @SerialName("paddockId") val areaId: String,
        val name: String,
        val status: AreaStatus,
        val note: String = "",
        val project: ProjectKind? = null,
    ) : Event

    @Serializable @SerialName("paddock_removed")
    data class AreaRemoved(@SerialName("paddockId") val areaId: String) : Event

    /** The owner's own choice of area for an observation, over the one worked out from its position. Null means none. */
    @Serializable @SerialName("area_chosen")
    data class AreaChosen(val observationId: String, val areaId: String?) : Event

    @Serializable @SerialName("checked")
    data class Checked(val areaId: String, val item: String, val done: Boolean) : Event

    /** A length measured on the ground. It gives a 3D model its scale, which photos alone cannot. */
    @Serializable @SerialName("measured")
    data class Measured(
        val id: String,
        val what: String,
        val metres: Double,
        val method: MeasureMethod,
        val areaId: String? = null,
        val photoSetId: String? = null,
        /** Give or take, in metres, as the person judged it. Null when not said. */
        val uncertaintyM: Double? = null,
        /** Who measured. Null when not said. */
        val observer: String? = null,
    ) : Event

    @Serializable @SerialName("measurement_removed")
    data class MeasurementRemoved(val measurementId: String) : Event

    @Serializable @SerialName("photo_set_started")
    data class PhotoSetStarted(val id: String, val subject: String, val areaId: String? = null) : Event

    @Serializable @SerialName("suggested")
    data class Suggested(
        val id: String,
        val source: SuggestionSource,
        val text: String,
        val tag: LandTag? = null,
        val confidence: Float? = null,
        /** Observation ids this rests on. Never empty. */
        val evidence: List<String>,
        val model: String,
        val at: LatLon? = null,
    ) : Event

    @Serializable @SerialName("decided")
    data class Decided(
        val suggestionId: String,
        val verdict: Verdict,
        val correctedText: String? = null,
        val correctedTag: LandTag? = null,
    ) : Event
}

data class Recorded(val seq: Long, val atMs: Long, val event: Event)

data class TrackPoint(
    val walkId: String,
    val position: Position,
    /** Satellite time of the fix, UTC milliseconds. */
    val timeMs: Long,
    val speedMps: Float? = null,
)
