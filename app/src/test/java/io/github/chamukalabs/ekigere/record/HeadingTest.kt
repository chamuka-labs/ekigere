package io.github.chamukalabs.ekigere.record

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

private const val TOLERANCE = 0.5

class HeadingTest {
    /** Unit quaternion as x, y, z, w for a rotation of [deg] about axis (ax, ay, az). */
    private fun quat(ax: Double, ay: Double, az: Double, deg: Double): DoubleArray {
        val n = sqrt(ax * ax + ay * ay + az * az)
        val half = Math.toRadians(deg) / 2
        val s = sin(half) / n
        return doubleArrayOf(ax * s, ay * s, az * s, cos(half))
    }

    /** Hamilton product a then b applied in device frame: world = a * b. */
    private fun mul(a: DoubleArray, b: DoubleArray): DoubleArray {
        val (ax, ay, az, aw) = a.toList()
        val (bx, by, bz, bw) = b.toList()
        return doubleArrayOf(
            aw * bx + ax * bw + ay * bz - az * by,
            aw * by - ax * bz + ay * bw + az * bx,
            aw * bz + ax * by - ay * bx + az * bw,
            aw * bw - ax * bx - ay * by - az * bz,
        )
    }

    private fun vector(q: DoubleArray) = floatArrayOf(q[0].toFloat(), q[1].toFloat(), q[2].toFloat(), q[3].toFloat())

    /** Tablet held upright facing north: device Y up, screen toward the user, so the back camera looks north. */
    private val uprightNorth = quat(1.0, 0.0, 0.0, 90.0)

    private fun yaw(deg: Double) = quat(0.0, 0.0, 1.0, -deg)

    @Test fun flatOnTableHasNoHeading() {
        assertNull(Heading.cameraHeadingDeg(floatArrayOf(0f, 0f, 0f, 1f)))
    }

    @Test fun uprightFacingNorth() {
        assertEquals(0.0, Heading.cameraHeadingDeg(vector(uprightNorth))!!, TOLERANCE)
    }

    @Test fun uprightTurnedToEachQuarter() {
        for (bearing in listOf(90.0, 180.0, 270.0)) {
            val q = mul(yaw(bearing), uprightNorth)
            assertEquals(bearing, Heading.cameraHeadingDeg(vector(q))!!, TOLERANCE)
        }
    }

    @Test fun rotatingTabletAboutCameraAxisKeepsHeading() {
        for (roll in listOf(0.0, 90.0, 180.0, 270.0)) {
            val q = mul(mul(yaw(60.0), uprightNorth), quat(0.0, 0.0, 1.0, roll))
            assertEquals(60.0, Heading.cameraHeadingDeg(vector(q))!!, TOLERANCE)
        }
    }

    @Test fun tiltedDownStillPointsSameWay() {
        val q = mul(mul(yaw(45.0), uprightNorth), quat(1.0, 0.0, 0.0, -50.0))
        assertNotNull(Heading.cameraHeadingDeg(vector(q)))
        assertEquals(45.0, Heading.cameraHeadingDeg(vector(q))!!, TOLERANCE)
    }

    @Test fun pointingAtTheGroundHasNoHeading() {
        val q = mul(uprightNorth, quat(1.0, 0.0, 0.0, -80.0))
        assertNull(Heading.cameraHeadingDeg(vector(q)))
    }

    @Test fun missingWIsDerived() {
        val q = uprightNorth
        val three = floatArrayOf(q[0].toFloat(), q[1].toFloat(), q[2].toFloat())
        assertEquals(0.0, Heading.cameraHeadingDeg(three)!!, TOLERANCE)
    }

    @Test fun declinationAndWrap() {
        assertEquals(2.0, Heading.trueHeadingDeg(358.0, 4.0), 1e-9)
        assertEquals(355.0, Heading.trueHeadingDeg(1.0, -6.0), 1e-9)
        assertEquals(-20.0, Heading.difference(350.0, 10.0), 1e-9)
    }
}
