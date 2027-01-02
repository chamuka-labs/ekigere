package io.github.chamukalabs.ekigere.update

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

private const val RELEASES = "https://api.github.com/repos/chamuka-labs/ekigere/releases"
private const val LIST_SIZE = 20
private const val TIMEOUT_MS = 30_000
private const val MAX_HOPS = 5
private const val MAX_TEXT_BYTES = 4 * 1024 * 1024
private const val BUFFER_BYTES = 64 * 1024
private const val PARTIAL = 206
private const val RANGE_NOT_SATISFIABLE = 416
private const val TOO_MANY_REQUESTS = 429
private val REDIRECTS = 300..399

/** GitHub answered, and the answer is no. */
class Refused(val status: Int) : IOException("HTTP $status") {
    val busy get() = status == HttpURLConnection.HTTP_FORBIDDEN || status == TOO_MANY_REQUESTS
}

/**
 * The only file that may use the network, which SourceRulesTest checks. It only reads, only from GitHub,
 * and sends nothing about the device: Android's own User-Agent would name its model.
 */
object GitHub {
    /** The stable release, or null when there is none yet. */
    fun stable(): String? = try {
        text("$RELEASES/latest")
    } catch (e: Refused) {
        if (e.status == HttpURLConnection.HTTP_NOT_FOUND) null else throw e
    }

    fun recent(): String = text("$RELEASES?per_page=$LIST_SIZE")

    /** Adds to [file] what is still missing of [bytes]. [onBytes] gets the size so far and may throw to stop. */
    fun download(url: String, file: File, bytes: Long, onBytes: (Long) -> Unit) {
        val have = file.length()
        open(url, if (have > 0) "bytes=$have-" else null).use { http ->
            if (http.responseCode == RANGE_NOT_SATISFIABLE) file.delete()
            val resumed = http.responseCode == PARTIAL
            if (!resumed && http.responseCode != HttpURLConnection.HTTP_OK) throw Refused(http.responseCode)
            var size = if (resumed) have else 0
            FileOutputStream(file, resumed).use { out ->
                http.inputStream.use { input ->
                    val buffer = ByteArray(BUFFER_BYTES)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        size += read
                        if (size > bytes) throw IOException("more data than announced")
                        out.write(buffer, 0, read)
                        onBytes(size)
                    }
                }
            }
            if (size < bytes) throw IOException("the connection ended early")
        }
    }

    private fun text(url: String): String = open(url, null).use { http ->
        if (http.responseCode != HttpURLConnection.HTTP_OK) throw Refused(http.responseCode)
        val out = ByteArrayOutputStream()
        http.inputStream.use { input ->
            val buffer = ByteArray(BUFFER_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                out.write(buffer, 0, read)
                if (out.size() > MAX_TEXT_BYTES) throw IOException("the answer is too long")
            }
        }
        out.toString("UTF-8")
    }

    /** Follows redirects itself, so that every hop is checked and not only the first. */
    private fun open(url: String, range: String?): HttpURLConnection {
        var next = URL(url)
        repeat(MAX_HOPS) {
            if (!trusted(next)) throw IOException("refused to contact ${next.host}")
            val http = next.openConnection() as HttpURLConnection
            http.instanceFollowRedirects = false
            http.connectTimeout = TIMEOUT_MS
            http.readTimeout = TIMEOUT_MS
            http.setRequestProperty("User-Agent", "Ekigere")
            // Gzip would change the byte count that resuming relies on.
            http.setRequestProperty("Accept-Encoding", "identity")
            range?.let { http.setRequestProperty("Range", it) }
            if (http.responseCode !in REDIRECTS) return http
            val location = http.getHeaderField("Location") ?: throw IOException("a redirect to nowhere")
            http.disconnect()
            next = URL(next, location)
        }
        throw IOException("too many redirects")
    }

    internal fun trusted(url: URL): Boolean =
        url.protocol == "https" && (url.host == "github.com" || url.host == "api.github.com" || url.host.endsWith(".githubusercontent.com"))

    private inline fun <T> HttpURLConnection.use(block: (HttpURLConnection) -> T): T = try {
        block(this)
    } finally {
        disconnect()
    }
}
