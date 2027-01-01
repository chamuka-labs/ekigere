package io.github.chamukalabs.ekigere

import io.github.chamukalabs.ekigere.core.AreaStatus
import io.github.chamukalabs.ekigere.core.Checklist
import io.github.chamukalabs.ekigere.core.Closing
import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.Geo
import io.github.chamukalabs.ekigere.core.HeadingQuality
import io.github.chamukalabs.ekigere.core.LandState
import io.github.chamukalabs.ekigere.core.LatLon
import io.github.chamukalabs.ekigere.core.LinkReason
import io.github.chamukalabs.ekigere.core.MeasureMethod
import io.github.chamukalabs.ekigere.core.ObservationKind
import io.github.chamukalabs.ekigere.core.OutlineMethod
import io.github.chamukalabs.ekigere.core.Position
import io.github.chamukalabs.ekigere.core.ProjectKind
import io.github.chamukalabs.ekigere.core.Recorded
import io.github.chamukalabs.ekigere.core.TrackPoint
import io.github.chamukalabs.ekigere.core.WalkLoop
import io.github.chamukalabs.ekigere.core.areaOf
import io.github.chamukalabs.ekigere.core.observationsIn
import io.github.chamukalabs.ekigere.core.reviewOf
import io.github.chamukalabs.ekigere.core.setAdvice
import io.github.chamukalabs.ekigere.core.sidesSeen
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Roughly one metre in degrees at the equator. */
private const val METRE = 0.000009

class AreaLinksTest {
    private var seq = 0L
    private val events = mutableListOf<Recorded>()
    private val state get() = LandState.of(events)

    private fun on(vararg added: Event) = added.forEach { events += Recorded(++seq, seq, it) }

    private fun at(east: Double, north: Double, accuracy: Float = 3f) = Position(0.5 + north * METRE, 0.7 + east * METRE, accuracy)

    private fun square(id: String, size: Double) = Event.AreaOutlined(
        id, OutlineMethod.WALKED, listOf(0.0 to 0.0, size to 0.0, size to size, 0.0 to size).map { (e, n) -> at(e, n).point },
    )

    private fun photo(id: String, position: Position?, heading: Float? = null, quality: HeadingQuality? = null) =
        Event.Observed(id, null, ObservationKind.PHOTO, position, heading, "$id.jpg", headingQuality = quality)

    private fun link(id: String) = state.areaOf(state.observations.getValue(id))

    @Test fun aPhotoBelongsToTheSmallestAreaItWasTakenIn() {
        on(square("field", 200.0), square("shed", 20.0), photo("in", at(10.0, 10.0)), photo("far", at(100.0, 100.0)))
        assertEquals("shed" to LinkReason.INSIDE, link("in")!!.let { it.area.id to it.reason })
        assertEquals("field", link("far")!!.area.id)
    }

    @Test fun outsideItCountsOnlyAtTheEdgeOrWhenTheCameraFacesIt() {
        on(square("a", 50.0), photo("edge", at(-5.0, 25.0), 270f), photo("facing", at(-25.0, 25.0), 90f), photo("away", at(-25.0, 25.0), 270f))
        on(photo("beyond", at(-60.0, 25.0), 90f), photo("turning", at(-25.0, 25.0), 90f, HeadingQuality.TURNING), photo("unsure", at(-25.0, 25.0), 90f, HeadingQuality.UNSURE), photo("rough", at(10.0, 10.0, 60f)), photo("lost", null))
        assertEquals(LinkReason.NEAR, link("edge")!!.reason)
        assertEquals(LinkReason.FACING, link("facing")!!.reason)
        listOf("away", "beyond", "unsure", "turning", "rough", "lost").forEach { assertNull(it, link(it)) }
    }

    @Test fun theOwnersChoiceWinsAndCanBeNone() {
        on(square("a", 50.0), square("b", 20.0), photo("p", at(10.0, 10.0)))
        on(Event.AreaChosen("p", "a"))
        assertEquals("a" to LinkReason.CHOSEN, link("p")!!.let { it.area.id to it.reason })
        on(Event.AreaChosen("p", null))
        assertNull(link("p"))
    }

    @Test fun aNewOutlineMovesOldPhotos() {
        on(square("a", 20.0), photo("p", at(60.0, 60.0)))
        assertNull(link("p"))
        on(square("a", 100.0))
        assertEquals(listOf("p"), state.observationsIn("a").map { it.id })
    }

    @Test fun aClosedWalkBecomesAnAreaAndALineDoesNot() {
        fun track(points: List<Position>) = points.mapIndexed { i, p -> TrackPoint("w", p, i * 1000L) }
        val circle = track((0..100).map { Math.toRadians(it * 3.6) }.map { at(40 * cos(it), 40 * sin(it)) })
        val line = track((0..100).map { at(it.toDouble(), 0.0) })
        val still = track((0..20).map { at(it % 2 * 1.5, it % 3 * 1.5) })
        assertTrue(WalkLoop.isLoop(circle))
        assertFalse(WalkLoop.isLoop(line))
        assertFalse(WalkLoop.isLoop(still))
        val lost = circle.filterIndexed { i, _ -> i !in 30..50 }
        assertFalse("A hole in the track is not closed silently", WalkLoop.isLoop(lost))
        assertTrue((WalkLoop.close("", lost) as Closing.Ready).warning!!.startsWith("The GPS was lost"))
        val ready = WalkLoop.close("", circle) as Closing.Ready
        on(WalkLoop.event("a", "w", ready))
        assertEquals("w", state.areas.getValue("a").current.fromWalkId)
        assertEquals(Math.PI * 1600, Geo.areaM2(ready.outline), 150.0)
    }

    @Test fun theChecklistReadsTheRecordsAndKeepsTicks() {
        on(square("a", 50.0), Event.AreaDescribed("a", "Barn", AreaStatus.IDEA, project = ProjectKind.BUILDING))
        fun open() = Checklist.of(ProjectKind.BUILDING).filterNot { Checklist.done(it, state, state.areas.getValue("a")) }.map { it.key }
        assertTrue("photos" in open() && "measured" in open() && "building_posts" in open())
        repeat(8) { on(photo("p$it", at(10.0, 10.0))) }
        repeat(2) { on(Event.Measured("m$it", "wall", 3.0, MeasureMethod.TAPE, "a")) }
        on(Event.Measured("guess", "roof", 3.0, MeasureMethod.ESTIMATE, "a"), Event.Checked("a", "building_posts", true))
        assertFalse("photos" in open() || "building_posts" in open())
        assertTrue("An estimate is not a measurement", "measured" in open())
        on(Event.Measured("m3", "post", 3.0, MeasureMethod.LASER, "a"), Event.Checked("a", "building_posts", false))
        assertFalse("measured" in open())
        assertTrue("building_posts" in open())
        on(Event.AreaDescribed("a", "Barn 2", AreaStatus.IDEA))
        assertEquals("A save without a project keeps it", ProjectKind.BUILDING, state.areas.getValue("a").project)
    }

    @Test fun aPhotoSetKnowsItsWeakJoinsAndSides() {
        on(square("a", 50.0), Event.PhotoSetStarted("s", "Shed", "a"))
        listOf(null to 0f, 0.7f to 45f, 0.2f to 90f, 0f to 350f).forEachIndexed { i, (share, heading) ->
            on(Event.Observed("p$i", null, ObservationKind.PHOTO, null, heading, "p$i.jpg", photoSetId = "s", overlap = share))
        }
        val review = state.reviewOf("s")
        assertEquals(listOf(4, 2, 3), listOf(review.photos, review.weakLinks, review.sides))
        assertEquals("a", link("p0")!!.area.id)
        assertEquals(8, sidesSeen((0 until 360 step 10).map { it.toFloat() }))
        assertEquals(5, listOf(null, 0f, 0.3f, 0.6f, 0.95f).map(::setAdvice).distinct().size)
    }
}
