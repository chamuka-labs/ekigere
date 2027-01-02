package io.github.chamukalabs.ekigere.update

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The README promises that records never leave by network. This keeps the network in the one file that fetches updates. */
class SourceRulesTest {
    private val network = Regex("""java\.net|javax\.net|java\.nio\.channels\.\w*Socket|okhttp|URLConnection|\b\w*Socket(Factory|Channel|Address)?\b|DownloadManager|WebView|android\.net\.http|setConnected\(true\)""")

    @Test
    fun onlyTheUpdaterUsesTheNetwork() {
        val sources = File("src/main").walk().filter { it.extension == "kt" || it.extension == "java" }.toList()
        assertTrue("no sources found", sources.size > 20)
        assertEquals(listOf("GitHub.kt"), sources.filter { network.containsMatchIn(it.readText()) }.map { it.name })
    }

    /** So the one file cannot send a record either: it knows nothing of the rest of the app, and only reads. */
    @Test
    fun theUpdaterCannotSendRecords() {
        val source = File("src/main/java/io/github/chamukalabs/ekigere/update/GitHub.kt").readText()
        assertEquals(null, Regex("""import io\.github|import android|doOutput|outputStream|requestMethod""").find(source)?.value)
    }
}
