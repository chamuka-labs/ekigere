package io.github.chamukalabs.ekigere.record

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import io.github.chamukalabs.ekigere.EkigereApp
import io.github.chamukalabs.ekigere.core.HeadingQuality
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class CompassAccuracy { GOOD, LOW, UNRELIABLE }

/** Pure math from a rotation vector to the compass bearing of the back camera. */
object Heading {
    /** Closer than this to straight up or down, the camera has no meaningful bearing. */
    const val MAX_TILT_FROM_VERTICAL_DEG = 20.0
    private const val FULL_CIRCLE = 360.0

    /**
     * The back camera looks along the device -Z axis. [rotationVector] is x, y, z and optionally w of
     * TYPE_ROTATION_VECTOR (device to world: X east, Y north, Z up). Returns degrees from magnetic north, or null.
     */
    fun cameraHeadingDeg(rotationVector: FloatArray): Double? {
        val (east, north, up) = cameraAxis(rotationVector)
        val horizontal = sqrt(east * east + north * north)
        val length = sqrt(horizontal * horizontal + up * up)
        if (length == 0.0) return null
        if (horizontal / length < sin(Math.toRadians(MAX_TILT_FROM_VERTICAL_DEG))) return null
        return normalize(Math.toDegrees(atan2(east, north)))
    }

    /** World direction of the device -Z axis: minus the third column of the rotation matrix. */
    fun cameraAxis(rotationVector: FloatArray): Triple<Double, Double, Double> {
        val x = rotationVector[0].toDouble()
        val y = rotationVector[1].toDouble()
        val z = rotationVector[2].toDouble()
        val w = if (rotationVector.size >= 4) rotationVector[3].toDouble() else sqrt((1 - x * x - y * y - z * z).coerceAtLeast(0.0))
        val r2 = 2 * x * z + 2 * y * w
        val r5 = 2 * y * z - 2 * x * w
        val r8 = 1 - 2 * x * x - 2 * y * y
        return Triple(-r2, -r5, -r8)
    }

    fun trueHeadingDeg(magneticDeg: Double, declinationDeg: Double) = normalize(magneticDeg + declinationDeg)

    fun normalize(deg: Double): Double = ((deg % FULL_CIRCLE) + FULL_CIRCLE) % FULL_CIRCLE

    /** Smallest angle between two bearings, for smoothing across north. */
    fun difference(a: Double, b: Double): Double {
        val d = normalize(a - b)
        return if (d > FULL_CIRCLE / 2) d - FULL_CIRCLE else d
    }
}

private const val SAMPLING_RATE = SensorManager.SENSOR_DELAY_GAME
private const val NS_PER_MS = 1_000_000L
private const val DECLINATION_REFRESH_DEG = 0.1
private const val LOW_ACCURACY_RAD = 0.35f

/** Back camera bearing from true north. Runs while anyone holds it, like [Locator]. */
class Compass(context: Context) {
    private val app = context.applicationContext as? EkigereApp
    private val manager = context.getSystemService(SensorManager::class.java)
    private val sensor: Sensor? = manager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val holders = mutableSetOf<Any>()
    private val filter = HeadingFilter()
    private var declination: Double = 0.0
    private var declinationAt: Pair<Double, Double>? = null
    private var status = CompassAccuracy.UNRELIABLE

    private val _heading = MutableStateFlow<Float?>(null)
    val heading: StateFlow<Float?> = _heading
    private val _accuracy = MutableStateFlow(CompassAccuracy.UNRELIABLE)

    /** LOW or UNRELIABLE means: ask the user to move the tablet in a figure of eight. */
    val accuracy: StateFlow<CompassAccuracy> = _accuracy

    private val _quality = MutableStateFlow(HeadingQuality.UNSURE)

    /** Kept with each photo: whether its direction can be believed. */
    val quality: StateFlow<HeadingQuality> = _quality

    /** False when declination is unknown because there has been no fix yet; the bearing is then magnetic. */
    val isTrueNorth get() = declinationAt != null

    val available get() = sensor != null

    fun acquire(holder: Any) {
        if (!holders.add(holder) || holders.size > 1 || sensor == null) return
        manager.registerListener(listener, sensor, SAMPLING_RATE)
    }

    fun release(holder: Any) {
        if (!holders.remove(holder) || holders.isNotEmpty()) return
        manager?.unregisterListener(listener)
        filter.reset()
        _heading.value = null
        _quality.value = HeadingQuality.UNSURE
    }

    private fun refreshDeclination() {
        val location = app?.locator?.fix?.value?.location ?: return
        val last = declinationAt
        val moved = last == null || abs(last.first - location.latitude) > DECLINATION_REFRESH_DEG ||
            abs(last.second - location.longitude) > DECLINATION_REFRESH_DEG
        if (!moved) return
        val field = GeomagneticField(location.latitude.toFloat(), location.longitude.toFloat(), location.altitude.toFloat(), location.time)
        declination = field.declination.toDouble()
        declinationAt = location.latitude to location.longitude
    }

    private fun onRotation(timeMs: Long, values: FloatArray) {
        refreshDeclination()
        // values[4] is the estimated heading accuracy in radians, or -1 when the sensor does not give one.
        val vague = values.size > 4 && values[4] > LOW_ACCURACY_RAD
        _accuracy.value = if (vague && status == CompassAccuracy.GOOD) CompassAccuracy.LOW else status
        val magnetic = Heading.cameraHeadingDeg(values)
        if (magnetic == null) {
            filter.reset()
            _heading.value = null
            _quality.value = HeadingQuality.UNSURE
            return
        }
        filter.add(timeMs, Heading.trueHeadingDeg(magnetic, declination))
        _heading.value = filter.bearing?.toFloat()
        _quality.value = when {
            _accuracy.value != CompassAccuracy.GOOD -> HeadingQuality.UNSURE
            filter.settling() -> HeadingQuality.TURNING
            else -> HeadingQuality.STEADY
        }
    }

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            status = accuracyOf(event.accuracy)
            onRotation(event.timestamp / NS_PER_MS, event.values)
        }

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {
            status = accuracyOf(accuracy)
            _accuracy.value = status
        }
    }

    private fun accuracyOf(status: Int) = when (status) {
        SensorManager.SENSOR_STATUS_ACCURACY_HIGH, SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM -> CompassAccuracy.GOOD
        SensorManager.SENSOR_STATUS_ACCURACY_LOW -> CompassAccuracy.LOW
        else -> CompassAccuracy.UNRELIABLE
    }
}
