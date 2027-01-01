package io.github.chamukalabs.ekigere.core

/** Smaller than this, a closed walk is someone standing about and not an outline. */
private const val MIN_LOOP_M2 = 50.0

private const val GAP_MS = 15_000L
private const val GAP_WARN_M = 10.0

/** Turns a recorded walk into an outline, by the same rules as an outline walked on purpose. */
object WalkLoop {
    fun draftOf(areaId: String, track: List<TrackPoint>): AreaDraft =
        track.fold(AreaDraft(areaId, OutlineMethod.WALKED)) { draft, point -> draft.withFix(point.position) }

    /** Like closing an outline walked on purpose, and also says when the GPS was away for part of the line. */
    fun close(areaId: String, track: List<TrackPoint>): Closing {
        val closing = draftOf(areaId, track).close()
        val gap = longestGapM(track)
        if (closing !is Closing.Ready || gap < GAP_WARN_M) return closing
        val missing = "The GPS was lost for ${gap.toInt()} m of this walk. A straight line fills it."
        return closing.copy(warning = listOfNotNull(missing, closing.warning).joinToString(" "))
    }

    private fun longestGapM(track: List<TrackPoint>): Double =
        track.filter { AreaDraft.usable(it.position) }.zipWithNext()
            .filter { (a, b) -> b.timeMs - a.timeMs > GAP_MS }
            .maxOfOrNull { (a, b) -> Geo.distanceM(a.position.point, b.position.point) } ?: 0.0

    /** True when the walk came back to where it began, so offering it as an area makes sense. */
    fun isLoop(track: List<TrackPoint>): Boolean {
        val ready = close("", track) as? Closing.Ready ?: return false
        return ready.warning == null && Geo.areaM2(ready.outline) >= MIN_LOOP_M2
    }

    fun event(areaId: String, walkId: String, ready: Closing.Ready) =
        Event.AreaOutlined(areaId, OutlineMethod.WALKED, ready.outline, ready.accuracyM, fromWalkId = walkId)
}
