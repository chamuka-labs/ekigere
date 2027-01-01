package io.github.chamukalabs.ekigere.ui.capture

import io.github.chamukalabs.ekigere.core.MarkerType
import io.github.chamukalabs.ekigere.core.Position
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MarkerNamesTest {
    @Test fun firstOfEachType() {
        assertEquals("GATE1", MarkerNames.next(MarkerType.GATE, emptyList()))
        assertEquals("PD01-C1", MarkerNames.next(MarkerType.CORNER, emptyList()))
    }

    @Test fun nextFreeNumber() {
        assertEquals("GATE3", MarkerNames.next(MarkerType.GATE, listOf("GATE1", "GATE2", "WATER7", "GATEWAY")))
    }

    @Test fun cornersFollowLatestArea() {
        val names = listOf("PD01-C1", "PD01-C2", "PD02-C1", "PD02-C2", "PD02-C3")
        assertEquals("PD02-C4", MarkerNames.next(MarkerType.CORNER, names))
        assertEquals("PD03-C1", MarkerNames.next(MarkerType.CORNER, names, newArea = true))
    }

    @Test fun averageWeightsByAccuracy() {
        val good = Position(0.5, 0.7, 2f)
        val poor = Position(0.5002, 0.7002, 20f)
        val mean = MarkerNames.average(listOf(good, poor))!!
        assertEquals(0.5 + 0.0002 / 101, mean.lat, 1e-9)
        assertEquals(2f, mean.accuracyM)
        assertNull(MarkerNames.average(emptyList()))
    }
}
