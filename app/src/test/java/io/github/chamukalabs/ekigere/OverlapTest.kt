package io.github.chamukalabs.ekigere

import io.github.chamukalabs.ekigere.capture3d.Grey
import io.github.chamukalabs.ekigere.capture3d.Overlaps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

private const val WIDE = 1400
private const val FRAME_W = 480
private const val FRAME_H = 360

class OverlapTest {
    /** A made-up wall of random bricks. */
    private fun wall(seed: Int): Grey {
        val random = Random(seed)
        val values = IntArray(WIDE * FRAME_H) { 120 }
        repeat(1500) {
            val x = random.nextInt(WIDE - 30)
            val y = random.nextInt(FRAME_H - 30)
            val w = random.nextInt(8, 30)
            val h = random.nextInt(8, 30)
            val shade = random.nextInt(256)
            for (row in y until y + h) values.fill(shade, row * WIDE + x, row * WIDE + x + w)
        }
        return Grey(WIDE, FRAME_H, values)
    }

    private fun frame(wall: Grey, left: Int, noise: Int = 0): Grey {
        val random = Random(left)
        return Grey(FRAME_W, FRAME_H, IntArray(FRAME_W * FRAME_H) { i ->
            val shade = wall.values[i / FRAME_W * WIDE + left + i % FRAME_W]
            (shade + if (noise == 0) 0 else random.nextInt(-noise, noise)).coerceIn(0, 255)
        })
    }

    private fun share(a: Grey, b: Grey) = Overlaps.between(Overlaps.view(a), Overlaps.view(b)).share

    @Test fun measuresHowMuchTwoFramesShare() {
        val wall = wall(1)
        assertEquals(1f, share(frame(wall, 0), frame(wall, 0)), 0.01f)
        assertEquals(0.75f, share(frame(wall, 0), frame(wall, 120)), 0.06f)
        assertEquals(0.5f, share(frame(wall, 0, noise = 8), frame(wall, 240, noise = 8)), 0.06f)
    }

    @Test fun differentPlacesShareNothing() {
        assertEquals(0f, share(frame(wall(1), 0), frame(wall(1), 700)), 0f)
        assertEquals(0f, share(frame(wall(1), 0), frame(wall(2), 0)), 0f)
    }

    @Test fun aBlankFrameIsNoMatchAndNoCrash() {
        val blank = Grey(FRAME_W, FRAME_H, IntArray(FRAME_W * FRAME_H) { 90 })
        assertEquals(0f, share(blank, frame(wall(1), 0)), 0f)
        assertTrue(Overlaps.view(Grey(5, 5, IntArray(25))).spots.isEmpty())
    }
}
