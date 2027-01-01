package io.github.chamukalabs.ekigere

import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.Geo
import io.github.chamukalabs.ekigere.core.LandState
import io.github.chamukalabs.ekigere.core.LatLon
import io.github.chamukalabs.ekigere.core.OutlineMethod
import io.github.chamukalabs.ekigere.core.AreaStatus
import io.github.chamukalabs.ekigere.core.Recorded
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CoreTest {
    private val square = listOf(LatLon(0.5, 0.7), LatLon(0.501, 0.7), LatLon(0.501, 0.701), LatLon(0.5, 0.701))

    private fun fold(vararg events: Event) = LandState.of(events.mapIndexed { i, e -> Recorded(i + 1L, i * 1000L, e) })

    @Test fun areaOfAKnownSquare() {
        // 0.001 degrees is 111.195 m on this sphere.
        assertEquals(111.195 * 111.195, Geo.areaM2(square), 5.0)
        assertEquals(Geo.areaM2(square), Geo.areaM2(square.reversed()), 1e-6)
    }

    @Test fun simplifyKeepsCornersAndDropsStraightPoints() {
        val line = listOf(LatLon(0.5, 0.7), LatLon(0.5, 0.7005), LatLon(0.5, 0.701), LatLon(0.501, 0.701))
        assertEquals(listOf(line[0], line[2], line[3]), Geo.simplify(line, 3.0))
    }

    @Test fun resizingAAreaKeepsItsHistoryAndName() {
        val state = fold(
            Event.AreaOutlined("p", OutlineMethod.WALKED, square, 6f),
            Event.AreaDescribed("p", "Top", AreaStatus.PLANNED),
            Event.AreaOutlined("p", OutlineMethod.DRAWN, square.take(3)),
        )
        val area = state.areas.getValue("p")
        assertEquals(listOf(1, 2), area.versions.map { it.version })
        assertEquals("Top", area.name)
        assertEquals(square, area.versions.first().outline)
    }

    @Test fun anUnfinishedWalkIsStillOpen() {
        val started = Event.WalkStarted("w", "test")
        assertEquals("w", fold(started).openWalk?.id)
        assertNull(fold(started, Event.WalkEnded("w")).openWalk)
    }

    @Test fun eventsAboutUnknownThingsAreIgnored() {
        assertEquals(LandState(), fold(Event.WalkEnded("x"), Event.AreaDescribed("x", "n", AreaStatus.IDEA)))
    }
}
