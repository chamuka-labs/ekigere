package io.github.chamukalabs.ekigere.export

import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.LandState
import io.github.chamukalabs.ekigere.core.Recorded
import io.github.chamukalabs.ekigere.core.TrackPoint
import io.github.chamukalabs.ekigere.core.Zone
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

sealed interface ExportResult {
    val message: String

    /** [folder] is the path under the shared storage root, for example Documents/Ekigere/2026-12-31_0830. */
    data class Done(val folder: String, val files: Int, val mediaMissing: Int, override val message: String, val mediaWithheld: Int = 0) : ExportResult

    data class Failed(override val message: String) : ExportResult
}

/** Where files go. Everything created stays hidden until [publish], and [discard] removes only what this export created. */
interface ExportSink {
    fun create(path: String): OutputStream

    fun read(path: String): InputStream

    fun publish()

    fun discard()
}

class ExportData(
    val state: LandState,
    val events: List<Recorded>,
    val appVersion: String,
    val nowMs: Long,
    val track: (String) -> Iterable<TrackPoint>,
    /** Null when the file is missing on the phone. */
    val openMedia: (String) -> InputStream?,
    /** Names this device in an Ekifo batch, without saying what or whose it is. */
    val sourceKey: String,
    /** False leaves the photos and voice notes out on purpose. The manifest says so and still names each one. */
    val withMedia: Boolean = true,
)

private const val TEXT_FILES = 13
/** Written last: an export without it was not finished, or not copied whole. */
const val INDEX_FILE = "export.json"
const val INDEX_FORMAT = "ekigere.export"
const val INDEX_VERSION = 1
/** The largest batch Ekifo takes. */
private const val EKIFO_MAX_BYTES = 8 * 1024 * 1024
private const val COPY_BUFFER_BYTES = 64 * 1024
private const val MEDIA_DIR = "media"

const val MEDIA_OK = "ok"
const val MEDIA_MISSING = "missing"
const val MEDIA_WITHHELD = "withheld"

private class Digest(val size: Long, val sha256: String)

private class ExportFailure(message: String) : Exception(message)

fun runExport(data: ExportData, sink: ExportSink, folder: String, onProgress: (done: Int, total: Int) -> Unit): ExportResult {
    val mediaNames = data.events.mapNotNull { (it.event as? Event.Observed)?.file }.distinct()
    val total = TEXT_FILES + mediaNames.size
    var done = 0
    fun step() = onProgress(++done, total)
    val written = mutableListOf<String>()
    fun text(path: String, write: (Appendable) -> Unit) {
        sink.writeText(path, write)
        written += path
        step()
    }
    try {
        text("walks.gpx") { GpxWriter.write(it, data.state, data.track, "Ekigere ${data.appVersion}") }
        text("land.geojson") { GeoJsonWriter.writeLand(it, data.state, data.track) }
        text("area-versions.geojson") { GeoJsonWriter.writeVersions(it, data.state) }
        text("land.kml") { KmlWriter.write(it, data.state, data.track) }
        text("observations.csv") { CsvWriter.writeObservations(it, data.state) }
        text("measurements.csv") { CsvWriter.writeMeasurements(it, data.state) }
        text("photo-sets.csv") { CsvWriter.writePhotoSets(it, data.state) }
        var trackPoints = 0
        text("track.csv") { trackPoints = CsvWriter.writeTrack(it, data.state, data.track) }
        text("events.jsonl") { EventsWriter.write(it, data.events) }
        val manifest = StringBuilder().apply { Csv.row(this, listOf("path", "size_bytes", "sha256", "status")) }
        val digests = mutableMapOf<String, String>()
        var copied = 0
        var withheld = 0
        var missing = 0
        for (name in mediaNames) {
            val digest = if (data.withMedia) copyMedia(data, sink, name) else data.openMedia(name)?.let(::hashOf)
            val path = "$MEDIA_DIR/$name"
            if (digest == null) {
                missing++
                Csv.row(manifest, listOf(Csv.cell(path), "", "", MEDIA_MISSING))
            } else {
                digests[name] = digest.sha256
                val status = if (data.withMedia) MEDIA_OK.also { copied++ } else MEDIA_WITHHELD.also { withheld++ }
                Csv.row(manifest, listOf(Csv.cell(path), digest.size.toString(), digest.sha256, status))
            }
            step()
        }
        text("$MEDIA_DIR/manifest.csv") { it.append(manifest) }
        // After the copy, so that the batch can name each file by what was actually written.
        val writer = EkifoWriter(data.state, data.events, data.sourceKey, data.nowMs, digests)
        val batch = StringBuilder().also { writer.write(it) }.toString()
        val tooBig = batch.toByteArray().size > EKIFO_MAX_BYTES
        text("ekifo.ndjson") { it.append(batch) }
        val facts = RunFacts(trackPoints, copied, missing, withheld)
        text("README.txt") { ReadmeWriter.write(it, data.state, data.events, facts, data.appVersion, data.nowMs) }
        val index = indexText(data, facts, written.associateWith { hashOf(sink.read(it)) })
        sink.writeText(INDEX_FILE) { it.append(index) }
        step()
        sink.publish()
        return ExportResult.Done(folder, total, facts.mediaMissing, doneMessage(folder, facts, tooBig), facts.mediaWithheld)
    } catch (e: Throwable) {
        runCatching { sink.discard() }
        if (e is CancellationException) throw e
        return ExportResult.Failed("The export did not finish and nothing was kept. ${e.message ?: e.javaClass.simpleName}")
    }
}

private fun doneMessage(folder: String, facts: RunFacts, tooBig: Boolean): String {
    val ekifo = if (tooBig) " ekifo.ndjson is over 8 MB, which Ekifo refuses. The other files are complete." else ""
    val missing = if (facts.mediaMissing > 0) " ${facts.mediaMissing} media files were missing on the phone." else ""
    val withheld = if (facts.mediaWithheld > 0) " ${facts.mediaWithheld} photos and voice notes were left out, so this is not a full copy." else ""
    return "Saved to $folder.$withheld$missing$ekifo"
}

/** What a complete export holds, so that a copy can be checked against it. Photos and voice notes are in media/manifest.csv. */
private fun indexText(data: ExportData, facts: RunFacts, files: Map<String, Digest>): String = buildJsonObject {
    put("format", INDEX_FORMAT)
    put("version", INDEX_VERSION)
    put("app_version", data.appVersion)
    put("made_at_ms", data.nowMs)
    put("zone", Zone.id.toString())
    put("source_key", data.sourceKey)
    putJsonObject("counts") {
        put("events", data.events.size)
        put("track_points", facts.trackPoints)
        put("walks", data.state.walks.size)
        put("media_ok", facts.mediaCopied)
        put("media_missing", facts.mediaMissing)
        put("media_withheld", facts.mediaWithheld)
    }
    putJsonArray("files") {
        files.forEach { (path, digest) ->
            addJsonObject {
                put("path", path)
                put("size", digest.size)
                put("sha256", digest.sha256)
            }
        }
    }
}.toString() + "\n"

private fun ExportSink.writeText(path: String, write: (Appendable) -> Unit) {
    create(path).bufferedWriter(Charsets.UTF_8).use { write(it) }
}

/** Copies byte for byte, then reads the written copy back and compares it to the source. Null when the source is missing. */
private fun copyMedia(data: ExportData, sink: ExportSink, name: String): Digest? {
    val source = data.openMedia(name) ?: return null
    val path = "$MEDIA_DIR/$name"
    val digest = MessageDigest.getInstance("SHA-256")
    var size = 0L
    source.use { input ->
        sink.create(path).use { output ->
            val buffer = ByteArray(COPY_BUFFER_BYTES)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
                output.write(buffer, 0, n)
                size += n
            }
        }
    }
    val written = hashOf(sink.read(path))
    val sourceHex = hex(digest.digest())
    if (written.size != size || written.sha256 != sourceHex) throw ExportFailure("The copy of $name did not match the original.")
    return Digest(size, sourceHex)
}

private fun hashOf(input: InputStream): Digest {
    val digest = MessageDigest.getInstance("SHA-256")
    var size = 0L
    input.use {
        val buffer = ByteArray(COPY_BUFFER_BYTES)
        while (true) {
            val n = it.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
            size += n
        }
    }
    return Digest(size, hex(digest.digest()))
}

private fun hex(bytes: ByteArray): String {
    val digits = "0123456789abcdef"
    val out = StringBuilder(bytes.size * 2)
    for (b in bytes) out.append(digits[(b.toInt() shr 4) and 0xF]).append(digits[b.toInt() and 0xF])
    return out.toString()
}
