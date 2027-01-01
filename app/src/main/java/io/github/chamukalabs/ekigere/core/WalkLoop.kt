package io.github.chamukalabs.ekigere.core

/** Smaller than this, a closed walk is someone standing about and not an outline. */
private const val MIN_LOOP_M2 = 50.0

/** Turns a recorded walk into an outline, by the same rules as an outline walked on purpose. */
object WalkLoop {
    fun draftOf(areaId: String, track: List<TrackPoint>): AreaDraft =
        track.fold(AreaDraft(areaId, OutlineMethod.WALKED)) { draft, point -> draft.withFix(point.position) }

    /** True when the walk came back to where it began, so offering it as an area makes sense. */
    fun isLoop(track: List<TrackPoint>): Boolean {
        val ready = draftOf("", track).close() as? Closing.Ready ?: return false
        return ready.warning == null && Geo.areaM2(ready.outline) >= MIN_LOOP_M2
    }

    fun event(areaId: String, walkId: String, ready: Closing.Ready) =
        Event.AreaOutlined(areaId, OutlineMethod.WALKED, ready.outline, ready.accuracyM, fromWalkId = walkId)
}
