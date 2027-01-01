package io.github.chamukalabs.ekigere.record

import kotlin.math.abs
import kotlin.math.exp

/** Turning faster than this, the direction at the press is not the direction in the photo. */
private const val TURN_LIMIT_DEG_PER_S = 12.0
private const val SMOOTHING_MS = 120.0
private const val RATE_WINDOW_MS = 200L

/** After a turn the sensor still catches up for this long. */
private const val SETTLE_MS = 500L

/** Smooths bearings by time and not by sample, so a slow sensor lags no more than a fast one, and tells when the device turns. */
class HeadingFilter {
    private var lastMs = 0L
    private var markMs = 0L
    private var markDeg = 0.0
    private var turnedMs: Long? = null
    var bearing: Double? = null
        private set

    fun add(timeMs: Long, deg: Double) {
        val previous = bearing
        if (previous == null) {
            bearing = deg
            lastMs = timeMs
            markMs = timeMs
            markDeg = deg
            turnedMs = timeMs
            return
        }
        val share = 1 - exp(-(timeMs - lastMs).coerceAtLeast(0) / SMOOTHING_MS)
        bearing = Heading.normalize(previous + share * Heading.difference(deg, previous))
        lastMs = timeMs
        val window = timeMs - markMs
        if (window < RATE_WINDOW_MS) return
        if (abs(Heading.difference(deg, markDeg)) * 1000 / window > TURN_LIMIT_DEG_PER_S) turnedMs = timeMs
        markMs = timeMs
        markDeg = deg
    }

    /** True while turning, just after it, and just after the compass started. */
    fun settling(): Boolean = turnedMs?.let { lastMs - it < SETTLE_MS } ?: true

    fun reset() {
        bearing = null
        turnedMs = null
    }
}
