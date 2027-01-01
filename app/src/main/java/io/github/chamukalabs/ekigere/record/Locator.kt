package io.github.chamukalabs.ekigere.record

import android.annotation.SuppressLint
import android.content.Context
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.github.chamukalabs.ekigere.core.Position
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

private const val FIX_INTERVAL_MS = 1_000L

/** Older than this, a fix is no longer "here". Walking pace covers about 7 m in this time. */
const val FRESH_FIX_MS = 5_000L

data class Fix(val location: Location) {
    fun ageMs() = (SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / 1_000_000

    fun position() = Position(
        lat = location.latitude,
        lon = location.longitude,
        accuracyM = location.accuracy,
        altitudeM = if (location.hasAltitude()) location.altitude else null,
        ageMs = ageMs(),
    )
}

data class Satellites(val used: Int = 0, val visible: Int = 0)

/**
 * The satellite receiver only: Android's own GPS provider, never the network or a last known position.
 * It runs while anyone holds it, so the screen and the recorder can share it.
 */
class Locator(context: Context) {
    private val manager = context.getSystemService(LocationManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val holders = mutableSetOf<Any>()
    private val sinks = mutableListOf<(Fix) -> Unit>()

    private val _fix = MutableStateFlow<Fix?>(null)
    val fix: StateFlow<Fix?> = _fix
    private val _satellites = MutableStateFlow(Satellites())
    val satellites: StateFlow<Satellites> = _satellites

    /** The position to pin something to, or null when the last fix is too old to be here. */
    fun freshPosition(): Position? = _fix.value?.takeIf { it.ageMs() <= FRESH_FIX_MS }?.position()

    fun gpsEnabled() = manager.isProviderEnabled(LocationManager.GPS_PROVIDER)

    fun addSink(sink: (Fix) -> Unit) { sinks += sink }
    fun removeSink(sink: (Fix) -> Unit) { sinks -= sink }

    @SuppressLint("MissingPermission")
    fun acquire(holder: Any) {
        if (!holders.add(holder) || holders.size > 1) return
        manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, FIX_INTERVAL_MS, 0f, listener, Looper.getMainLooper())
        manager.registerGnssStatusCallback(gnss, handler)
    }

    fun release(holder: Any) {
        if (!holders.remove(holder) || holders.isNotEmpty()) return
        manager.removeUpdates(listener)
        manager.unregisterGnssStatusCallback(gnss)
        _satellites.value = Satellites()
    }

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            // A fix without an accuracy cannot be judged, so it is not used.
            if (!location.hasAccuracy()) return
            val fix = Fix(location)
            _fix.value = fix
            sinks.toList().forEach { it(fix) }
        }

        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit

        @Deprecated("Called by Android 10 and older, and it crashes there when it is missing")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    private val gnss = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            _satellites.value = Satellites((0 until status.satelliteCount).count(status::usedInFix), status.satelliteCount)
        }
    }
}
