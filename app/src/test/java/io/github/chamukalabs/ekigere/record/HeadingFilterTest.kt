package io.github.chamukalabs.ekigere.record

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

private const val STEP_MS = 20L

class HeadingFilterTest {
    private val filter = HeadingFilter()
    private var now = 0L

    private fun run(ms: Long, bearing: (Long) -> Double) {
        val from = now
        while (now < from + ms) {
            filter.add(now, Heading.normalize(bearing(now - from)))
            now += STEP_MS
        }
    }

    @Test fun settlesWhenHeldStillAndNotBefore() {
        run(200) { 359.0 }
        assertTrue(filter.settling())
        run(600) { 359.0 }
        assertFalse(filter.settling())
    }

    @Test fun aTurnIsSeenAndFollowedAcrossNorth() {
        run(1000) { 350.0 }
        run(1000) { 350 + it * 0.045 }
        assertTrue(filter.settling())
        assertTrue("lag", abs(Heading.difference(filter.bearing!!, 35.0)) < 7)
        run(700) { 35.0 }
        assertFalse(filter.settling())
        assertEquals(35.0, filter.bearing!!, 0.5)
    }

    @Test fun anUnsteadyHandIsNotATurn() {
        run(1500) { 90 + if (it / STEP_MS % 2 == 0L) 0.6 else -0.6 }
        assertFalse(filter.settling())
    }
}
