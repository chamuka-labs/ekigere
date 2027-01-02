package io.github.chamukalabs.ekigere.restore

import io.github.chamukalabs.ekigere.core.Recorded
import io.github.chamukalabs.ekigere.core.TrackPoint
import java.io.File
import java.io.FileOutputStream

/** The record table, as a restore needs it. */
interface RecordTable {
    fun isEmpty(): Boolean

    /** All or nothing, keeping each record's number. Fails when the table is not empty. */
    fun insertIntoEmpty(events: List<Recorded>, track: List<TrackPoint>)
}

private const val PLAN = "moving.txt"

/**
 * Puts an export onto a device that has no records, and on no other. Files are copied and checked beside the records
 * first, so a device that dies half way is still empty on the next start, see [finishInterrupted].
 */
class Restorer(private val table: RecordTable, private val mediaDir: File, private val staging: File) {
    private val plan = File(staging, PLAN)

    fun isEmpty() = table.isEmpty() && mediaDir.listFiles().isNullOrEmpty()

    fun restore(contents: ExportContents, source: ExportSource, onProgress: (done: Int, total: Int) -> Unit) {
        check(contents.whole) { "This export is not whole, so nothing was restored." }
        check(isEmpty()) { "This device already has records, so nothing was restored." }
        staging.deleteRecursively()
        check(staging.mkdirs()) { "No room to prepare the restore." }
        var restored = false
        try {
            contents.media.forEachIndexed { i, media ->
                copy(source, media)
                onProgress(i + 1, contents.media.size)
            }
            write(plan, contents.media.joinToString("") { it.name + "\n" }.toByteArray())
            mediaDir.mkdirs()
            for (media in contents.media) {
                check(File(staging, media.name).renameTo(File(mediaDir, media.name))) { "A file could not be moved into place." }
            }
            table.insertIntoEmpty(contents.events, contents.track)
            restored = true
        } finally {
            // Even if records arrived meanwhile, such as a walk started during the restore, these files go back.
            if (!restored && plan.isFile) remove(plan.readLines())
            staging.deleteRecursively()
        }
    }

    /** For a start of the app: takes back the files of a restore that never reached the records. */
    fun finishInterrupted() {
        if (!staging.exists()) return
        if (plan.isFile && table.isEmpty()) remove(plan.readLines())
        staging.deleteRecursively()
    }

    private fun remove(names: List<String>) = names.filter(::isSafeName).forEach { File(mediaDir, it).delete() }

    private fun copy(source: ExportSource, media: MediaFile) {
        val input = source.open("media/${media.name}") ?: error("${media.name} is no longer in the export.")
        val found = FileOutputStream(File(staging, media.name)).use { output ->
            digestOf(input, output).also { output.fd.sync() }
        }
        check(found.sha256 == media.sha256) { "${media.name} changed while it was copied." }
    }

    private fun write(file: File, bytes: ByteArray) = FileOutputStream(file).use {
        it.write(bytes)
        it.fd.sync()
    }
}
