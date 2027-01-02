package io.github.chamukalabs.ekigere.restore

import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.Position
import io.github.chamukalabs.ekigere.core.Recorded
import io.github.chamukalabs.ekigere.core.TrackPoint
import io.github.chamukalabs.ekigere.export.INDEX_FILE
import io.github.chamukalabs.ekigere.export.INDEX_FORMAT
import io.github.chamukalabs.ekigere.export.INDEX_VERSION
import io.github.chamukalabs.ekigere.export.MEDIA_MISSING
import io.github.chamukalabs.ekigere.export.MEDIA_OK
import io.github.chamukalabs.ekigere.export.MEDIA_WITHHELD
import java.io.InputStream
import java.security.MessageDigest
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/** One export folder, wherever it is. Paths are relative to it, such as "media/manifest.csv". */
fun interface ExportSource {
    /** Null when the export has no such file. */
    fun open(path: String): InputStream?
}

/** [blocks] means the records themselves cannot be trusted, so nothing is restored from this export. */
data class Problem(val text: String, val blocks: Boolean)

/** A photo or voice note that is in the export and matches its checksum. */
data class MediaFile(val name: String, val size: Long, val sha256: String)

class ExportContents(
    val events: List<Recorded>,
    val track: List<TrackPoint>,
    /** Only the files that can be restored. */
    val media: List<MediaFile>,
    val withheld: Int,
    val missing: Int,
    val damaged: Int,
    val sourceKey: String?,
    val problems: List<Problem>,
) {
    val whole get() = problems.none { it.blocks }
}

private const val EVENTS = "events.jsonl"
private const val TRACK = "track.csv"
private const val MANIFEST = "media/manifest.csv"
private const val README = "README.txt"
private const val NEWER = "This export was made by a newer Ekigere. Update this app first."
private const val COPY_BYTES = 64 * 1024
private val SAFE_NAME = Regex("[A-Za-z0-9._-]+")

/** Strict on purpose: a field this app does not know would be lost in a restore. */
private val strict = Json

internal fun isSafeName(name: String) = SAFE_NAME.matches(name) && name != "." && name != ".."

internal class Digest(val size: Long, val sha256: String)

internal fun digestOf(input: InputStream, copyTo: java.io.OutputStream? = null): Digest {
    val digest = MessageDigest.getInstance("SHA-256")
    var size = 0L
    input.use {
        val buffer = ByteArray(COPY_BYTES)
        while (true) {
            val n = it.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
            copyTo?.write(buffer, 0, n)
            size += n
        }
    }
    return Digest(size, digest.digest().joinToString("") { "%02x".format(it) })
}

private class Reading(val source: ExportSource) {
    val problems = mutableListOf<Problem>()

    fun blocking(text: String) = problems.add(Problem(text, true))

    fun note(text: String) = problems.add(Problem(text, false))

    fun text(path: String): String? = source.open(path)?.use { it.readBytes().toString(Charsets.UTF_8) }
}

/** Reads an export and checks it. Nothing is written anywhere. */
fun readExport(source: ExportSource): ExportContents {
    val reading = Reading(source)
    val index = reading.index()
    val events = reading.events()
    val track = reading.track()
    val readme = reading.text(README)
    if (index != null) {
        reading.countsMatch(index.events, index.trackPoints, events.size, track.size)
    } else if (reading.problems.none { it.text == NEWER }) {
        // Exports made before export.json only carry their counts in the README.
        val expectedEvents = readme?.count("Events: ")
        val expectedPoints = readme?.count("Track points: ")
        if (expectedEvents == null || expectedPoints == null) {
            reading.blocking("There is no export.json and no README.txt with counts, so nothing shows this export is whole.")
        } else {
            reading.note("There is no export.json, so only the counts in README.txt could be checked.")
            reading.countsMatch(expectedEvents, expectedPoints, events.size, track.size)
        }
    }
    val media = reading.media(events)
    val key = index?.sourceKey ?: reading.text("ekifo.ndjson")?.let { Regex("src:ekigere-([A-Za-z0-9]+)").find(it)?.groupValues?.get(1) }
    return ExportContents(events, track, media.files, media.withheld, media.missing, media.damaged, key, reading.problems)
}

private fun String.count(label: String) = lineSequence().firstOrNull { it.startsWith(label) }?.removePrefix(label)?.trim()?.toIntOrNull()

private fun Reading.countsMatch(events: Int, points: Int, readEvents: Int, readPoints: Int) {
    if (events != readEvents) blocking("$EVENTS holds $readEvents records and the export says $events.")
    if (points != readPoints) blocking("$TRACK holds $readPoints points and the export says $points.")
}

private class Index(val events: Int, val trackPoints: Int, val sourceKey: String?)

private fun JsonObject.field(name: String) = getValue(name).jsonPrimitive

private fun Reading.index(): Index? {
    val text = text(INDEX_FILE) ?: return null
    return try {
        val root = strict.parseToJsonElement(text).jsonObject
        require(root.field("format").content == INDEX_FORMAT)
        if (root.field("version").int != INDEX_VERSION) {
            blocking(NEWER)
            return null
        }
        for (entry in root.getValue("files").jsonArray.map { it.jsonObject }) {
            val path = entry.field("path").content
            val name = path.removePrefix("media/")
            require(isSafeName(name))
            val found = source.open(path)?.let { digestOf(it) }
            when {
                found == null -> if (path == EVENTS || path == TRACK || path == MANIFEST) blocking("$path is not there.") else note("$path is not there.")
                found.size != entry.field("size").long || found.sha256 != entry.field("sha256").content ->
                    if (path == EVENTS || path == TRACK || path == MANIFEST) blocking("$path is damaged or cut short.") else note("$path has been changed or cut short.")
            }
        }
        val counts = root.getValue("counts").jsonObject
        Index(counts.field("events").int, counts.field("track_points").int, root["source_key"]?.jsonPrimitive?.contentOrNull)
    } catch (e: Exception) {
        blocking("$INDEX_FILE cannot be read. The copy may be cut short.")
        null
    }
}

private fun Reading.events(): List<Recorded> {
    val text = text(EVENTS) ?: run {
        blocking("$EVENTS is not there.")
        return emptyList()
    }
    val out = mutableListOf<Recorded>()
    var lastSeq = 0L
    text.lineSequence().filter { it.isNotEmpty() }.forEachIndexed { i, line ->
        val recorded = try {
            val root = strict.parseToJsonElement(line).jsonObject
            Recorded(root.field("seq").long, root.field("at_ms").long, strict.decodeFromJsonElement(Event.serializer(), root.getValue("event")))
        } catch (e: Exception) {
            val cut = !line.endsWith("}")
            blocking(if (cut) "$EVENTS is cut off at line ${i + 1}." else "$EVENTS line ${i + 1} cannot be read. $NEWER")
            return out
        }
        val file = (recorded.event as? Event.Observed)?.file
        if (recorded.seq <= lastSeq || (file != null && !isSafeName(file))) {
            blocking("$EVENTS line ${i + 1} is not something Ekigere writes.")
            return out
        }
        lastSeq = recorded.seq
        out.add(recorded)
    }
    return out
}

private fun Reading.track(): List<TrackPoint> {
    val text = text(TRACK) ?: run {
        blocking("$TRACK is not there.")
        return emptyList()
    }
    return try {
        val rows = csvRows(text)
        val column = rows.first().withIndex().associate { (i, name) -> name to i }
        rows.drop(1).map { row ->
            fun cell(name: String) = row[column.getValue(name)]
            val position = Position(
                cell("lat").toDouble(), cell("lon").toDouble(), cell("accuracy_m").toFloat(),
                cell("altitude_m").toDoubleOrNull(), cell("age_ms").toLong(),
            )
            TrackPoint(cell("walk_id"), position, Instant.parse(cell("time_utc")).toEpochMilli(), cell("speed_mps").toFloatOrNull())
        }
    } catch (e: Exception) {
        blocking("$TRACK cannot be read. The copy may be cut short.")
        emptyList()
    }
}

private class Media(val files: List<MediaFile>, val withheld: Int, val missing: Int, val damaged: Int)

private fun Reading.media(events: List<Recorded>): Media {
    val files = mutableListOf<MediaFile>()
    var withheld = 0
    var missing = 0
    var damaged = 0
    val listed = mutableSetOf<String>()
    val text = text(MANIFEST) ?: run {
        blocking("$MANIFEST is not there.")
        return Media(files, 0, 0, 0)
    }
    try {
        for (row in csvRows(text).drop(1)) {
            val (path, size, sha256, status) = row
            val name = path.removePrefix("media/")
            require(isSafeName(name))
            listed += name
            when (status) {
                MEDIA_WITHHELD -> withheld++
                MEDIA_MISSING -> missing++
                MEDIA_OK -> {
                    val found = source.open(path)?.let { digestOf(it) }
                    if (found != null && found.size == size.toLong() && found.sha256 == sha256) files += MediaFile(name, found.size, sha256) else damaged++
                }
                else -> blocking("$MANIFEST has a status this app does not know. $NEWER")
            }
        }
    } catch (e: Exception) {
        blocking("$MANIFEST cannot be read. The copy may be cut short.")
    }
    val unlisted = events.mapNotNull { (it.event as? Event.Observed)?.file }.distinct().count { it !in listed }
    if (unlisted > 0) blocking("$unlisted photos or voice notes in the records are not in $MANIFEST.")
    if (damaged > 0) note("$damaged photos or voice notes are damaged or not there. The copy may be cut short.")
    if (missing > 0) note("$missing photos or voice notes were already missing on the device that made this export.")
    if (withheld > 0) note("$withheld photos and voice notes were left out of this export on purpose.")
    return Media(files, withheld, missing, damaged)
}
