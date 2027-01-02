package io.github.chamukalabs.ekigere.export

import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.LandState
import io.github.chamukalabs.ekigere.core.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.security.MessageDigest

class ExporterTest {
    private val photoBytes = ByteArray(200_000) { (it * 31).toByte() }

    private fun data(vararg events: Event, media: Map<String, ByteArray> = mapOf("p1.jpg" to photoBytes)): ExportData {
        val recorded = recorded(*events)
        return ExportData(
            state = LandState.of(recorded),
            events = recorded,
            appVersion = "9.9",
            nowMs = T0,
            track = { _ -> listOf(fix(0, 0.5, 0.7), fix(5, 0.5001, 0.7)) },
            openMedia = { name -> media[name]?.let { ByteArrayInputStream(it) } },
            sourceKey = "test",
        )
    }

    private val fullEvents = arrayOf(
        Event.WalkStarted(WALK, "tablet"),
        photo("p1"),
        photo("p2", position = null),
        suggestion("s1"),
        suggestion("s2"),
        Event.Decided("s2", Verdict.REJECTED),
        Event.ObservationRemoved("p2"),
    )

    @Test fun writesEveryFileAndVerifiesTheMediaCopy() {
        val sink = MemorySink()
        val progress = mutableListOf<Pair<Int, Int>>()
        val result = runExport(data(*fullEvents), sink, "Documents/Ekigere/x") { d, t -> progress += d to t }
        assertTrue(result.toString(), result is ExportResult.Done)
        assertTrue(sink.published)
        val expected = listOf(
            "walks.gpx", "land.geojson", "area-versions.geojson", "land.kml", "observations.csv", "track.csv",
            "measurements.csv", "photo-sets.csv", "ekifo.ndjson",
            "events.jsonl", "media/p1.jpg", "media/manifest.csv", "README.txt", "export.json",
        )
        assertEquals(expected.sorted(), sink.files.keys.sorted())
        assertTrue(photoBytes.contentEquals(sink.files.getValue("media/p1.jpg")))
        val sha = MessageDigest.getInstance("SHA-256").digest(photoBytes).joinToString("") { "%02x".format(it) }
        assertTrue(sink.text("media/manifest.csv").contains("media/p1.jpg,200000,$sha,ok"))
        assertTrue(sink.text("media/manifest.csv").contains("media/p2.jpg,,,missing"))
        assertTrue(sink.text("ekifo.ndjson").contains("\"value\":\"$sha\""))
        assertEquals(progress.last().second, progress.last().first)
        assertEquals((1..progress.size).toList(), progress.map { it.first })
    }

    @Test fun missingMediaIsListedNotDropped() {
        val sink = MemorySink()
        val result = runExport(data(Event.WalkStarted(WALK, "t"), photo("gone"), media = emptyMap()), sink, "f") { _, _ -> }
        assertEquals(1, (result as ExportResult.Done).mediaMissing)
        assertTrue(sink.text("media/manifest.csv").contains("media/gone.jpg,,,missing"))
        assertTrue(sink.text("README.txt").contains("Media files missing on the phone: 1"))
    }

    @Test fun readmeCountsWhatIsNotOnTheMaps() {
        val sink = MemorySink()
        runExport(data(*fullEvents), sink, "f") { _, _ -> }
        val readme = sink.text("README.txt")
        assertTrue(readme.contains("Photos: 1"))
        assertTrue(readme.contains("Suggestions rejected: 1"))
        assertTrue(readme.contains("Items removed by the user: 1"))
        assertTrue(readme.contains("reconnaissance only"))
        assertTrue(readme.contains("--allow-smaller"))
        assertTrue(readme.contains("Ekigere 9.9"))
        assertFalse(readme.contains("\u2014"))
        assertTrue(sink.text("events.jsonl").lines().count { it.isNotEmpty() } == fullEvents.size)
    }

    @Test fun emptyStateStillExportsEverything() {
        val sink = MemorySink()
        val result = runExport(data(), sink, "f") { _, _ -> }
        assertTrue(result is ExportResult.Done)
        assertEquals(13, sink.files.size)
        xml(sink.text("walks.gpx"))
        xml(sink.text("land.kml"))
        assertEquals(0, sink.text("events.jsonl").length)
    }

    @Test fun aFailureRemovesOnlyWhatThisExportMadeAndSaysSoPlainly() {
        val sink = MemorySink(failOnCreate = "land.kml")
        val result = runExport(data(*fullEvents), sink, "f") { _, _ -> }
        assertTrue(result is ExportResult.Failed)
        assertTrue(result.message.startsWith("The export did not finish and nothing was kept."))
        assertTrue(sink.discarded)
        assertFalse(sink.published)
    }

    @Test fun aCopyThatDoesNotMatchTheOriginalFailsTheExport() {
        val sink = MemorySink(corruptCopies = true)
        val result = runExport(data(*fullEvents), sink, "f") { _, _ -> }
        assertTrue(result is ExportResult.Failed)
        assertTrue(result.message.contains("did not match"))
        assertTrue(sink.discarded)
    }
}
