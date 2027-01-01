package io.github.chamukalabs.ekigere.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.chamukalabs.ekigere.EkigereApp
import io.github.chamukalabs.ekigere.core.Geo
import io.github.chamukalabs.ekigere.core.TrackPoint
import io.github.chamukalabs.ekigere.record.FRESH_FIX_MS
import io.github.chamukalabs.ekigere.record.Fix
import io.github.chamukalabs.ekigere.record.Satellites
import kotlinx.coroutines.delay
import java.util.Locale

private const val TICK_MS = 1_000L

/** Points worse than this would add zigzag distance nobody walked. */
private const val DISTANCE_ACCURACY_M = 20f

@Composable
fun WalkStatus(app: EkigereApp, modifier: Modifier = Modifier) {
    val fix by app.locator.fix.collectAsStateWithLifecycle()
    val satellites by app.locator.satellites.collectAsStateWithLifecycle()
    val state by app.store.state.collectAsStateWithLifecycle()
    val track by app.liveTrack.collectAsStateWithLifecycle()
    val failure by app.storageFailure.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(TICK_MS)
        }
    }
    val walked = remember(track.size / DISTANCE_EVERY_POINTS, state.openWalk?.id) { distanceM(track) }
    // Reading the clock here makes the age count up even when no new fix arrives.
    val gps = now.let { gpsText(fix, satellites, app.locator.gpsEnabled()) }
    Column(
        modifier.widthIn(max = MAX_WIDTH).background(LandColors.PAPER, CORNER).padding(horizontal = Space.L, vertical = Space.M),
        verticalArrangement = Arrangement.spacedBy(Space.S),
    ) {
        failure?.let { Text(it, style = Type.SECTION.copy(color = LandColors.AVOID)) }
        state.openWalk?.let {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.XL)) {
                Fact(duration(now - it.startedMs), "walking")
                Fact(distance(walked), "walked, about")
                Fact("${track.size}", "points saved")
            }
        }
        Column {
            Text(gps.first, style = Type.SECTION)
            Text(gps.second, style = Type.DETAIL)
        }
    }
}

private val MAX_WIDTH = 460.dp
private const val DISTANCE_EVERY_POINTS = 10

private fun distanceM(track: List<TrackPoint>) =
    Geo.lengthM(Geo.simplify(track.filter { it.position.accuracyM <= DISTANCE_ACCURACY_M }.map { it.position.point }, 3.0))

/** How good the position is now, and what stands behind that. */
private fun gpsText(fix: Fix?, satellites: Satellites, enabled: Boolean): Pair<String, String> {
    if (!enabled) return "Location is off" to "Turn it on in the device settings."
    val seen = "${satellites.used} of ${satellites.visible} satellites used"
    if (fix == null) return "Looking for GPS" to "Stand in the open. $seen."
    val ageMs = fix.ageMs()
    if (ageMs > FRESH_FIX_MS) return "GPS lost ${duration(ageMs)} ago" to seen
    return String.format(Locale.US, "GPS within %.0f m", fix.location.accuracy) to seen
}

private fun duration(ms: Long): String {
    val seconds = ms / 1000
    return when {
        seconds < 60 -> "$seconds s"
        seconds < 3600 -> "${seconds / 60} min"
        else -> "${seconds / 3600} h ${seconds % 3600 / 60} min"
    }
}

private fun distance(m: Double) =
    if (m < 1000) "${m.toInt()} m" else String.format(Locale.US, "%.1f km", m / 1000)
