package io.github.chamukalabs.ekigere.export

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import io.github.chamukalabs.ekigere.EkigereApp
import io.github.chamukalabs.ekigere.core.LandState
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val ROOT = "Documents/Ekigere"
private const val SAME_MINUTE_LIMIT = 100

/** Writes under Documents/Ekigere with MediaStore, which needs no storage permission. Files stay pending until [publish]. */
class MediaStoreSink(private val resolver: ContentResolver, private val folder: String) : ExportSink {
    private val collection: Uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    private val created = LinkedHashMap<String, Uri>()

    override fun create(path: String): OutputStream {
        val directory = path.substringBeforeLast('/', "")
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, path.substringAfterLast('/'))
            // No MIME_TYPE on purpose: Android guesses it from the extension and keeps names such as walks.gpx as they are.
            put(MediaStore.MediaColumns.RELATIVE_PATH, listOf(ROOT, folder, directory).filter { it.isNotEmpty() }.joinToString("/"))
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: error("The phone would not create $path.")
        created[path] = uri
        return resolver.openOutputStream(uri, "w") ?: error("The phone would not open $path for writing.")
    }

    override fun read(path: String): InputStream {
        val uri = created[path] ?: error("$path was not written.")
        return resolver.openInputStream(uri) ?: error("The phone would not open $path for reading.")
    }

    override fun publish() {
        val visible = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        created.values.forEach { resolver.update(it, visible, null, null) }
    }

    override fun discard() {
        created.values.forEach { runCatching { resolver.delete(it, null, null) } }
        created.clear()
    }

    companion object {
        /** The stamp itself, or the stamp with a number when an earlier export from the same minute already exists. */
        fun freeFolder(resolver: ContentResolver, stamp: String): String {
            val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            fun taken(name: String) = resolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                arrayOf("$ROOT/$name/%"),
                null,
            )?.use { it.count > 0 } ?: false
            if (!taken(stamp)) return stamp
            return (2..SAME_MINUTE_LIMIT).map { "${stamp}_$it" }.firstOrNull { !taken(it) } ?: "${stamp}_${System.currentTimeMillis()}"
        }
    }
}

/** Runs on the IO dispatcher. [onProgress] is called from that thread. */
suspend fun exportAll(app: EkigereApp, withMedia: Boolean, onProgress: (done: Int, total: Int) -> Unit): ExportResult =
    withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val events = app.store.events()
        val data = ExportData(
            state = LandState.of(events),
            events = events,
            appVersion = appVersionOf(app),
            nowMs = now,
            track = app.store::track,
            openMedia = { name -> app.store.mediaFile(name).takeIf { it.isFile }?.inputStream() },
            sourceKey = app.settings.sourceKey,
            withMedia = withMedia,
        )
        val folder = MediaStoreSink.freeFolder(app.contentResolver, Fmt.folderStamp(now))
        runExport(data, MediaStoreSink(app.contentResolver, folder), "Documents/Ekigere/$folder", onProgress)
    }

private fun appVersionOf(app: EkigereApp): String =
    runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull() ?: "unknown"
