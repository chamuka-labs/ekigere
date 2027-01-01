package io.github.chamukalabs.ekigere.export

import io.github.chamukalabs.ekigere.core.Zone
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

internal const val COORD_PLACES = 7
internal const val METRE_PLACES = 2
internal const val AREA_PLACES = 2
internal const val DEGREE_PLACES = 1

/** Every number and time that reaches a file goes through here, so the device locale can never change a decimal point. */
internal object Fmt {
    private val UTC = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT).withZone(ZoneOffset.UTC)
    private val LOCAL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
    private val FOLDER = DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmm", Locale.ROOT)

    fun utc(ms: Long): String = UTC.format(Instant.ofEpochMilli(ms))

    fun local(ms: Long): String = LOCAL.withZone(Zone.current).format(Instant.ofEpochMilli(ms))

    fun folderStamp(ms: Long): String = FOLDER.withZone(Zone.current).format(Instant.ofEpochMilli(ms))

    fun decimal(value: Double, places: Int): String {
        val text = String.format(Locale.ROOT, "%.${places}f", value)
        val trimmed = if ('.' in text) text.trimEnd('0').trimEnd('.') else text
        return if (trimmed == "-0") "0" else trimmed
    }

    fun decimalOrNull(value: Double?, places: Int): String? = value?.takeIf { it.isFinite() }?.let { decimal(it, places) }

    fun decimalOrNull(value: Float?, places: Int): String? = decimalOrNull(value?.toDouble(), places)

    fun coord(value: Double): String = decimal(value, COORD_PLACES)
}
