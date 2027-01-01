package io.github.chamukalabs.ekigere.ui.capture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.exifinterface.media.ExifInterface
import io.github.chamukalabs.ekigere.core.Position
import io.github.chamukalabs.ekigere.core.Zone
import java.io.File
import java.time.Instant
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private const val VIBRATE_MS = 40L
private const val MS_PER_SECOND = 1000L
private const val SECONDS_PER_MINUTE = 60L

private val TIME = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm:ss")

fun localTime(ms: Long): String = TIME.withZone(Zone.current).format(Instant.ofEpochMilli(ms))

fun clock(ms: Long): String {
    val seconds = ms / MS_PER_SECOND
    return "%d:%02d".format(seconds / SECONDS_PER_MINUTE, seconds % SECONDS_PER_MINUTE)
}

fun positionText(position: Position?): String =
    position?.let { "%.6f, %.6f within %d m".format(it.lat, it.lon, it.accuracyM.roundToInt()) }
        ?: "No position. There was no GPS fix."

fun headingText(deg: Float?): String = deg?.let { "Facing ${it.roundToInt()} degrees" } ?: "No direction"

fun vibrate(context: Context) {
    val vibrator = context.getSystemService(Vibrator::class.java) ?: return
    vibrator.vibrate(VibrationEffect.createOneShot(VIBRATE_MS, VibrationEffect.DEFAULT_AMPLITUDE))
}

/** Decodes at most about [maxSide] pixels on the long side and turns it upright. The full photo never loads. */
fun decodeUpright(file: File, maxSide: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
    val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    val degrees = runCatching { ExifInterface(file.path).rotationDegrees }.getOrDefault(0)
    if (degrees == 0) return bitmap
    val turned = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees.toFloat()) }, true)
    if (turned !== bitmap) bitmap.recycle()
    return turned
}
