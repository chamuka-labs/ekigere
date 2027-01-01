package io.github.chamukalabs.ekigere.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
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
    Column(
        modifier.background(LandColors.PAPER, RoundedCornerShape(12.dp)).padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        failure?.let { Text(it, color = LandColors.AVOID, style = MaterialTheme.typography.headlineSmall) }
        // Reading the clock here makes the age count up even when no new fix arrives.
        Text(
            now.let { gpsText(fix, satellites, app.locator.gpsEnabled()) },
            style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
        )
        state.openWalk?.let {
            Text(
                "Walking for ${duration(now - it.startedMs)}, about ${distance(walked)}, ${track.size} points saved",
                style = MaterialTheme.typography.titleLarge,
            )
        }
    }
}

private const val DISTANCE_EVERY_POINTS = 10

private fun distanceM(track: List<TrackPoint>) =
    Geo.lengthM(Geo.simplify(track.filter { it.position.accuracyM <= DISTANCE_ACCURACY_M }.map { it.position.point }, 3.0))

private fun gpsText(fix: Fix?, satellites: Satellites, enabled: Boolean): String {
    if (!enabled) return "Location is switched off. Turn it on in Settings."
    val seen = "${satellites.used} of ${satellites.visible} satellites"
    if (fix == null) return "Looking for GPS, $seen. Stand in the open."
    val ageMs = fix.ageMs()
    if (ageMs > FRESH_FIX_MS) return "GPS lost ${duration(ageMs)} ago, $seen"
    return String.format(Locale.US, "GPS within %.0f m, %s", fix.location.accuracy, seen)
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
