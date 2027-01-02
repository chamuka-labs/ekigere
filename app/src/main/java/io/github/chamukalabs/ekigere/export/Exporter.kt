package io.github.chamukalabs.ekigere.export

import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.LandState
import io.github.chamukalabs.ekigere.core.Recorded
import io.github.chamukalabs.ekigere.core.TrackPoint
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import kotlin.coroutines.cancellation.CancellationException

sealed interface ExportResult {
    val message: String

    /** [folder] is the path under the shared storage root, for example Documents/Ekigere/2026-12-31_0830. */
    data class Done(val folder: String, val files: Int, val mediaMissing: Int, override val message: String) : ExportResult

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
)

private const val TEXT_FILES = 12
/** The largest batch Ekifo takes. */
private const val EKIFO_MAX_BYTES = 8 * 1024 * 1024
private const val COPY_BUFFER_BYTES = 64 * 1024
private const val MEDIA_DIR = "media"

private class Digest(val size: Long, val sha256: String)

private class ExportFailure(message: String) : Exception(message)

fun runExport(data: ExportData, sink: ExportSink, folder: String, onProgress: (done: Int, total: Int) -> Unit): ExportResult {
    val mediaNames = data.events.mapNotNull { (it.event as? Event.Observed)?.file }.distinct()
    val total = TEXT_FILES + mediaNames.size
    var done = 0
    fun step() = onProgress(++done, total)
    try {
        sink.writeText("walks.gpx") { GpxWriter.write(it, data.state, data.track, "Ekigere ${data.appVersion}") }
        step()
        sink.writeText("land.geojson") { GeoJsonWriter.writeLand(it, data.state, data.track) }
        step()
        sink.writeText("area-versions.geojson") { GeoJsonWriter.writeVersions(it, data.state) }
        step()
        sink.writeText("land.kml") { KmlWriter.write(it, data.state, data.track) }
        step()
        sink.writeText("observations.csv") { CsvWriter.writeObservations(it, data.state) }
        step()
        sink.writeText("measurements.csv") { CsvWriter.writeMeasurements(it, data.state) }
        step()
        sink.writeText("photo-sets.csv") { CsvWriter.writePhotoSets(it, data.state) }
        step()
        var trackPoints = 0
        sink.writeText("track.csv") { trackPoints = CsvWriter.writeTrack(it, data.state, data.track) }
        step()
        sink.writeText("events.jsonl") { EventsWriter.write(it, data.events) }
        step()
        val manifest = StringBuilder().apply { Csv.row(this, listOf("path", "size_bytes", "sha256", "status")) }
        val digests = mutableMapOf<String, String>()
        for (name in mediaNames) {
            val digest = copyMedia(data, sink, name)
            val path = "$MEDIA_DIR/$name"
            if (digest == null) Csv.row(manifest, listOf(Csv.cell(path), "", "", "missing")) else {
                digests[name] = digest.sha256
                Csv.row(manifest, listOf(Csv.cell(path), digest.size.toString(), digest.sha256, "ok"))
            }
            step()
        }
        sink.writeText("$MEDIA_DIR/manifest.csv") { it.append(manifest) }
        step()
        // After the copy, so that the batch can name each file by what was actually written.
        val writer = EkifoWriter(data.state, data.events, data.sourceKey, data.nowMs, digests)
        val batch = StringBuilder().also { writer.write(it) }.toString()
        val tooBig = batch.toByteArray().size > EKIFO_MAX_BYTES
        sink.writeText("ekifo.ndjson") { it.append(batch) }
        step()
        val facts = RunFacts(trackPoints, digests.size, mediaNames.size - digests.size)
        sink.writeText("README.txt") { ReadmeWriter.write(it, data.state, data.events, facts, data.appVersion, data.nowMs) }
        step()
        sink.publish()
        return ExportResult.Done(folder, total, facts.mediaMissing, doneMessage(folder, facts, tooBig))
    } catch (e: Throwable) {
        runCatching { sink.discard() }
        if (e is CancellationException) throw e
        return ExportResult.Failed("The export did not finish and nothing was kept. ${e.message ?: e.javaClass.simpleName}")
    }
}

private fun doneMessage(folder: String, facts: RunFacts, tooBig: Boolean): String {
    val ekifo = if (tooBig) " ekifo.ndjson is over 8 MB, which Ekifo refuses. The other files are complete." else ""
    val missing = if (facts.mediaMissing > 0) " ${facts.mediaMissing} media files were missing on the phone." else ""
    return "Saved to $folder.$missing$ekifo"
}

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
