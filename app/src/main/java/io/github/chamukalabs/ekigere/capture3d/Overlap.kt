package io.github.chamukalabs.ekigere.capture3d

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

/** A small grey picture, one value from 0 to 255 per pixel. */
class Grey(val width: Int, val height: Int, val values: IntArray)

/** A spot that can be found again in another photo, with 256 brightness comparisons around it. */
class Spot(val x: Int, val y: Int, val bits: LongArray)

class View(val width: Int, val height: Int, val spots: List<Spot>)

/** [share] of the frame that both photos show, 0 when they cannot be tied together. [matches] is how many spots agree. */
data class Overlap(val share: Float, val matches: Int)

private const val EDGE = 18
private const val CELLS = 12
private const val SPOTS_PER_CELL = 5
private const val CORNER_STEP = 14
private const val CIRCLE_RUN = 9
private const val BITS = 256
private const val PATCH = 15
private const val MAX_DISTANCE = 64
private const val RATIO = 0.85
private const val ROUNDS = 400
private const val SEED = 7
private const val TOLERANCE_SHARE = 0.05
private const val MIN_AGREE = 14
private const val MIN_AGREE_SHARE = 0.25
private const val MIN_SCALE = 0.5
private const val MAX_SCALE = 2.0
private const val GRID = 20

private val CIRCLE = listOf(
    0 to -3, 1 to -3, 2 to -2, 3 to -1, 3 to 0, 3 to 1, 2 to 2, 1 to 3,
    0 to 3, -1 to 3, -2 to 2, -3 to 1, -3 to 0, -3 to -1, -2 to -2, -1 to -3,
)

/** The same random pairs every time, so bits from two photos mean the same. */
private val PAIRS: IntArray = Random(SEED).let { r -> IntArray(BITS * 4) { r.nextInt(-PATCH, PATCH + 1) } }

/**
 * Says how much two photos share, from the pictures alone: GPS and compass cannot tell one step from the next.
 * Finds corners, describes each by brightness comparisons, matches them, and keeps what one shift, turn and zoom explains.
 */
object Overlaps {
    fun view(grey: Grey): View {
        val smooth = smooth(grey)
        val cellW = maxOf(1, grey.width / CELLS)
        val cellH = maxOf(1, grey.height / CELLS)
        val spots = (0 until CELLS * CELLS).flatMap { cell ->
            strongest(grey, cell % CELLS * cellW, cell / CELLS * cellH, cellW, cellH)
        }.map { (x, y) -> Spot(x, y, describe(smooth, x, y)) }
        return View(grey.width, grey.height, spots)
    }

    fun between(a: View, b: View): Overlap {
        val matches = matches(a, b)
        if (matches.size < MIN_AGREE) return Overlap(0f, matches.size)
        val random = Random(SEED)
        val tolerance = a.width * TOLERANCE_SHARE
        val best = (0 until ROUNDS).mapNotNull { Similarity.from(matches.random(random), matches.random(random)) }
            .maxByOrNull { move -> matches.count { move.misses(it) <= tolerance } } ?: return Overlap(0f, 0)
        val agree = matches.count { best.misses(it) <= tolerance }
        if (agree < MIN_AGREE || agree < matches.size * MIN_AGREE_SHARE) return Overlap(0f, agree)
        return Overlap(best.sharedFrame(a, b), agree)
    }

    private fun strongest(g: Grey, left: Int, top: Int, w: Int, h: Int): List<Pair<Int, Int>> {
        val found = mutableListOf<Triple<Int, Int, Int>>()
        for (y in maxOf(EDGE, top) until minOf(g.height - EDGE, top + h)) {
            for (x in maxOf(EDGE, left) until minOf(g.width - EDGE, left + w)) {
                val score = cornerScore(g, x, y)
                if (score > 0) found += Triple(x, y, score)
            }
        }
        val kept = mutableListOf<Triple<Int, Int, Int>>()
        for (spot in found.sortedByDescending { it.third }) {
            if (kept.size == SPOTS_PER_CELL) break
            if (kept.none { abs(it.first - spot.first) < 4 && abs(it.second - spot.second) < 4 }) kept += spot
        }
        return kept.map { it.first to it.second }
    }

    /** Above zero when a long run of the circle around the pixel is all brighter or all darker than it. */
    private fun cornerScore(g: Grey, x: Int, y: Int): Int {
        val centre = g.values[y * g.width + x]
        val around = IntArray(CIRCLE.size) { i -> g.values[(y + CIRCLE[i].second) * g.width + x + CIRCLE[i].first] - centre }
        val run = maxOf(longestRun(around) { it > CORNER_STEP }, longestRun(around) { it < -CORNER_STEP })
        return if (run >= CIRCLE_RUN) around.sumOf { abs(it) } else 0
    }

    private inline fun longestRun(around: IntArray, holds: (Int) -> Boolean): Int {
        var run = 0
        var best = 0
        for (i in 0 until around.size * 2) {
            run = if (holds(around[i % around.size])) run + 1 else 0
            if (run > best) best = run
        }
        return minOf(best, around.size)
    }

    private fun describe(g: Grey, x: Int, y: Int): LongArray {
        val bits = LongArray(BITS / Long.SIZE_BITS)
        for (i in 0 until BITS) {
            val p = g.values[(y + PAIRS[i * 4 + 1]) * g.width + x + PAIRS[i * 4]]
            val q = g.values[(y + PAIRS[i * 4 + 3]) * g.width + x + PAIRS[i * 4 + 2]]
            if (p < q) bits[i / Long.SIZE_BITS] = bits[i / Long.SIZE_BITS] or (1L shl (i % Long.SIZE_BITS))
        }
        return bits
    }

    /** Mean of 5 by 5 pixels, so one noisy pixel cannot flip a comparison. */
    private fun smooth(g: Grey): Grey {
        val sums = Array(g.height + 1) { IntArray(g.width + 1) }
        for (y in 0 until g.height) for (x in 0 until g.width) {
            sums[y + 1][x + 1] = g.values[y * g.width + x] + sums[y][x + 1] + sums[y + 1][x] - sums[y][x]
        }
        return Grey(g.width, g.height, IntArray(g.values.size) { i ->
            val x = i % g.width
            val y = i / g.width
            val x0 = maxOf(0, x - 2)
            val y0 = maxOf(0, y - 2)
            val x1 = minOf(g.width, x + 3)
            val y1 = minOf(g.height, y + 3)
            (sums[y1][x1] - sums[y0][x1] - sums[y1][x0] + sums[y0][x0]) / ((x1 - x0) * (y1 - y0))
        })
    }

    private fun matches(a: View, b: View): List<Pair<Spot, Spot>> {
        val back = b.spots.map { nearest(it, a.spots)?.first }
        return a.spots.mapNotNull { spot ->
            val (index, clear) = nearest(spot, b.spots) ?: return@mapNotNull null
            if (clear && back[index]?.let(a.spots::get) === spot) spot to b.spots[index] else null
        }
    }

    /** Index of the closest spot, and whether it is clearly closer than the next one. */
    private fun nearest(spot: Spot, among: List<Spot>): Pair<Int, Boolean>? {
        var best = Int.MAX_VALUE
        var second = Int.MAX_VALUE
        var index = -1
        among.forEachIndexed { i, other ->
            val d = distance(spot.bits, other.bits)
            if (d < best) {
                second = best
                best = d
                index = i
            } else if (d < second) second = d
        }
        return if (index < 0) null else index to (best <= MAX_DISTANCE && best < second * RATIO)
    }

    private fun distance(a: LongArray, b: LongArray): Int = a.indices.sumOf { java.lang.Long.bitCount(a[it] xor b[it]) }
}

/** x' = p x - q y + dx, y' = q x + p y + dy: a shift, a turn and a zoom. */
private class Similarity(val p: Double, val q: Double, val dx: Double, val dy: Double) {
    fun misses(match: Pair<Spot, Spot>): Double {
        val (a, b) = match
        return hypot(p * a.x - q * a.y + dx - b.x, q * a.x + p * a.y + dy - b.y)
    }

    /** Share of [a]'s frame that lands inside [b]'s, counted on a grid. */
    fun sharedFrame(a: View, b: View): Float {
        var inside = 0
        for (row in 0 until GRID) for (column in 0 until GRID) {
            val x = (column + 0.5) * a.width / GRID
            val y = (row + 0.5) * a.height / GRID
            val toX = p * x - q * y + dx
            val toY = q * x + p * y + dy
            if (toX >= 0 && toX < b.width && toY >= 0 && toY < b.height) inside++
        }
        return inside.toFloat() / (GRID * GRID)
    }

    companion object {
        fun from(one: Pair<Spot, Spot>, two: Pair<Spot, Spot>): Similarity? {
            val ax = (two.first.x - one.first.x).toDouble()
            val ay = (two.first.y - one.first.y).toDouble()
            val bx = (two.second.x - one.second.x).toDouble()
            val by = (two.second.y - one.second.y).toDouble()
            val length = ax * ax + ay * ay
            if (length < EDGE * EDGE) return null
            val p = (ax * bx + ay * by) / length
            val q = (ax * by - ay * bx) / length
            if (hypot(p, q) !in MIN_SCALE..MAX_SCALE) return null
            return Similarity(p, q, one.second.x - p * one.first.x + q * one.first.y, one.second.y - q * one.first.x - p * one.first.y)
        }
    }
}
