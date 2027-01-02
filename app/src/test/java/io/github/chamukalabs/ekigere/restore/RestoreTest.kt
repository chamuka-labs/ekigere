package io.github.chamukalabs.ekigere.restore

import io.github.chamukalabs.ekigere.core.AreaStatus
import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.LandState
import io.github.chamukalabs.ekigere.core.LatLon
import io.github.chamukalabs.ekigere.core.MarkerType
import io.github.chamukalabs.ekigere.core.MeasureMethod
import io.github.chamukalabs.ekigere.core.ObservationKind
import io.github.chamukalabs.ekigere.core.Recorded
import io.github.chamukalabs.ekigere.core.SuggestionSource
import io.github.chamukalabs.ekigere.core.TrackPoint
import io.github.chamukalabs.ekigere.core.Verdict
import io.github.chamukalabs.ekigere.core.areaOf
import io.github.chamukalabs.ekigere.export.EkifoWriter
import io.github.chamukalabs.ekigere.export.ExportData
import io.github.chamukalabs.ekigere.export.ExportResult
import io.github.chamukalabs.ekigere.export.MemorySink
import io.github.chamukalabs.ekigere.export.T0
import io.github.chamukalabs.ekigere.export.WALK
import io.github.chamukalabs.ekigere.export.fix
import io.github.chamukalabs.ekigere.export.marker
import io.github.chamukalabs.ekigere.export.outline
import io.github.chamukalabs.ekigere.export.photo
import io.github.chamukalabs.ekigere.export.pos
import io.github.chamukalabs.ekigere.export.recorded
import io.github.chamukalabs.ekigere.export.runExport
import java.io.ByteArrayInputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private val NORTH = listOf(LatLon(0.501, 0.7), LatLon(0.501, 0.701), LatLon(0.502, 0.701), LatLon(0.502, 0.7))
private val SOUTH = listOf(LatLon(0.5, 0.7), LatLon(0.5, 0.701), LatLon(0.501, 0.701), LatLon(0.501, 0.7))

/** A made-up walk at site lab-01, near 0, 0: two areas, a gate, a photo, a voice note, an area move and a late correction. */
private val WALKED = arrayOf(
    Event.WalkStarted(WALK, "lab tablet"),
    outline("north", NORTH),
    outline("south", SOUTH),
    Event.AreaDescribed("south", "Room r1", AreaStatus.BUILT, "lab-01"),
    Event.AreaDescribed("north", "Yard", AreaStatus.IDEA),
    marker("gate", MarkerType.GATE, "GATE-01", pos(0.5004, 0.7004)),
    photo("p1", pos(0.5005, 0.7005)),
    Event.Observed("v1", WALK, ObservationKind.VOICE, pos(0.5006, 0.7006), file = "v1.wav"),
    Event.Suggested("t1", SuggestionSource.TRANSCRIPT, "the floor is wet, \"by the door\"", evidence = listOf("v1"), model = "test-model"),
    Event.Decided("t1", Verdict.CORRECTED, correctedText = "the floor is wet by the door"),
    // The area move: the owner says the voice note belongs to the yard, and the south outline is redrawn.
    Event.AreaChosen("v1", "north"),
    outline("south", SOUTH.map { LatLon(it.lat, it.lon + 0.0001) }),
    Event.Measured("m1", "long wall", 4.2, MeasureMethod.TAPE, "south", uncertaintyM = 0.05, observer = "Observer A"),
    photo("p2", position = null),
    Event.ObservationRemoved("p2"),
    Event.Annotated("p1", "late correction: this is the east wall, not the west", emptySet()),
    Event.WalkEnded(WALK),
)

private val MEDIA = mapOf(
    "p1.jpg" to ByteArray(90_000) { (it * 31).toByte() },
    "v1.wav" to ByteArray(40_000) { (it * 7).toByte() },
    "p2.jpg" to ByteArray(10) { 1 },
)

private val TRACK = listOf(fix(0, 0.5004, 0.7004, 1200.5), fix(5, 0.5005, 0.7005), fix(90, 0.5006, 0.7006))

private fun export(
    vararg events: Event = WALKED,
    media: Map<String, ByteArray> = MEDIA,
    withMedia: Boolean = true,
): MemorySink {
    val recorded = recorded(*events)
    val data = ExportData(
        LandState.of(recorded), recorded, "9.9", T0, { id -> TRACK.filter { it.walkId == id } },
        { name -> media[name]?.let { ByteArrayInputStream(it) } }, "lab01key", withMedia,
    )
    val sink = MemorySink()
    val result = runExport(data, sink, "f") { _, _ -> }
    assertTrue(result.toString(), result is ExportResult.Done)
    return sink
}

private fun MemorySink.source() = ExportSource { path -> files[path]?.let { ByteArrayInputStream(it) } }

private class Table(var failing: Boolean = false) : RecordTable {
    val events = mutableListOf<Recorded>()
    val track = mutableListOf<TrackPoint>()
    override fun isEmpty() = events.isEmpty() && track.isEmpty()
    override fun insertIntoEmpty(events: List<Recorded>, track: List<TrackPoint>) {
        if (failing) error("disk full")
        check(isEmpty())
        this.events += events
        this.track += track
    }
}

private fun batch(events: List<Recorded>) =
    StringBuilder().also { EkifoWriter(LandState.of(events), events, "lab01key", T0).write(it) }.toString()

class RestoreTest {
    @get:Rule val folder = TemporaryFolder()

    private fun restorer(table: Table, name: String = "device"): Pair<Restorer, File> {
        val media = folder.newFolder(name, "media")
        return Restorer(table, media, File(media.parentFile, "restore")) to media
    }

    @Test fun aSecondDeviceGetsTheSameWalkAreasMovesAndVoiceLinks() {
        val original = recorded(*WALKED)
        val contents = readExport(export().source())
        assertEquals(emptyList<String>(), contents.problems.map { it.text })
        assertEquals("lab01key", contents.sourceKey)

        val table = Table()
        val (restorer, mediaDir) = restorer(table)
        restorer.restore(contents, export().source()) { _, _ -> }

        assertEquals(original, table.events)
        val before = LandState.of(original)
        val after = LandState.of(table.events)
        assertEquals(before, after)
        for ((id, observation) in after.observations) {
            assertEquals(before.areaOf(before.observations.getValue(id))?.area?.id, after.areaOf(observation)?.area?.id)
        }
        assertEquals("north", after.areaOf(after.observations.getValue("v1"))?.area?.id)
        assertEquals(2, after.areas.getValue("south").versions.size)
        assertEquals(TRACK.map { it.timeMs }, table.track.map { it.timeMs })
        assertEquals(TRACK.map { it.position.point }, table.track.map { it.position.point })
        assertEquals(1200.5, table.track.first().position.altitudeM!!, 0.001)
        for ((name, bytes) in MEDIA) assertTrue(name, bytes.contentEquals(File(mediaDir, name).readBytes()))
        // The replacement names every record as the original did, so Ekifo sees one history.
        assertEquals(batch(original), batch(table.events))
    }

    @Test fun importingTheSameExportAgainChangesNothing() {
        val contents = readExport(export().source())
        val table = Table()
        val (restorer, _) = restorer(table)
        restorer.restore(contents, export().source()) { _, _ -> }

        assertEquals(Standing.SAME, compare(contents.events, table.events).standing)
        assertThrows(IllegalStateException::class.java) { restorer.restore(contents, export().source()) { _, _ -> } }
        assertEquals(WALKED.size, table.events.size)
        assertEquals(TRACK.size, table.track.size)
    }

    @Test fun aNewerEditHereIsNamedAndNeverOverwritten() {
        val old = readExport(export().source())
        val here = recorded(*WALKED, Event.Annotated("p1", "checked again", emptySet()))

        val c = compare(old.events, here)
        assertEquals(Standing.EXPORT_OLDER, c.standing)
        assertEquals(listOf("a photo"), c.changedHere)
        assertEquals(Standing.EXPORT_NEWER, compare(here, old.events).standing)

        val theirs = recorded(*WALKED, Event.Annotated("p1", "another view", emptySet()))
        val both = compare(theirs, here.map { if (it.seq == here.size.toLong()) it.copy(atMs = it.atMs + 1) else it })
        assertEquals(Standing.BOTH_CHANGED, both.standing)
        assertEquals(listOf("a photo"), both.changedInBoth)

        val table = Table().apply { events += here }
        val (restorer, _) = restorer(table)
        assertThrows(IllegalStateException::class.java) { restorer.restore(old, export().source()) { _, _ -> } }
        assertEquals(here, table.events)
    }

    @Test fun cutShortRecordFilesAreRefused() {
        for (file in listOf("events.jsonl", "track.csv", "media/manifest.csv", "export.json")) {
            val sink = export()
            sink.files[file] = sink.files.getValue(file).let { it.copyOf(it.size * 2 / 3) }
            val contents = readExport(sink.source())
            assertTrue(file, !contents.whole)
        }
        for (file in listOf("events.jsonl", "track.csv", "media/manifest.csv")) {
            val sink = export()
            sink.files.remove(file)
            assertTrue(file, !readExport(sink.source()).whole)
        }
    }

    @Test fun anOlderExportIsCheckedByTheCountsInItsReadme() {
        val older = export().apply { files.remove("export.json") }
        val contents = readExport(older.source())
        assertTrue(contents.whole)
        assertEquals("lab01key", contents.sourceKey)

        // Cut at a line end, so every remaining line still reads.
        val lines = older.text("events.jsonl").lines()
        older.files["events.jsonl"] = (lines.take(5).joinToString("\n") + "\n").toByteArray()
        assertTrue(!readExport(older.source()).whole)

        older.files.remove("README.txt")
        assertTrue(!readExport(older.source()).whole)
    }

    @Test fun aRecordFromANewerAppIsNotDropped() {
        val sink = export().apply { files.remove("export.json") }
        sink.files["events.jsonl"] = sink.text("events.jsonl").replaceFirst("\"walkId\"", "\"mood\":\"new\",\"walkId\"").toByteArray()
        val contents = readExport(sink.source())
        assertTrue(!contents.whole)
        assertTrue(contents.problems.any { "newer Ekigere" in it.text })
    }

    @Test fun aDamagedPhotoIsReportedAndTheRestStillComesBack() {
        val sink = export()
        sink.files["media/p1.jpg"] = byteArrayOf(1, 2, 3)
        val contents = readExport(sink.source())
        assertTrue(contents.whole)
        assertEquals(1, contents.damaged)
        val (restorer, mediaDir) = restorer(Table())
        restorer.restore(contents, sink.source()) { _, _ -> }
        assertTrue(!File(mediaDir, "p1.jpg").exists())
        assertTrue(File(mediaDir, "v1.wav").exists())
    }

    @Test fun withheldIsNotTheSameAsMissing() {
        val sink = export(media = MEDIA - "v1.wav", withMedia = false)
        val manifest = sink.text("media/manifest.csv")
        assertTrue(manifest, "media/v1.wav,,,missing" in manifest)
        assertTrue(manifest, Regex("media/p1.jpg,90000,[0-9a-f]{64},withheld").containsMatchIn(manifest))
        assertTrue("media/p1.jpg" !in sink.files)
        val contents = readExport(sink.source())
        assertTrue(contents.whole)
        assertEquals(2, contents.withheld)
        assertEquals(1, contents.missing)
        assertEquals(0, contents.damaged)
        // The Ekifo batch still names each withheld file by its checksum, so leaving it out retracts nothing.
        val full = export(media = MEDIA - "v1.wav")
        assertEquals(full.text("ekifo.ndjson"), sink.text("ekifo.ndjson"))
        assertNotEquals(full.text("media/manifest.csv"), manifest)
    }

    @Test fun aRestoreThatStopsHalfWayLeavesTheDeviceEmpty() {
        val contents = readExport(export().source())
        val table = Table(failing = true)
        val (restorer, mediaDir) = restorer(table)
        assertThrows(IllegalStateException::class.java) { restorer.restore(contents, export().source()) { _, _ -> } }
        assertTrue(restorer.isEmpty())
        assertTrue(mediaDir.listFiles().orEmpty().isEmpty())

        // The same, with the app killed after the files moved and before the records were written.
        val staging = File(mediaDir.parentFile, "restore").apply { mkdirs() }
        File(mediaDir, "p1.jpg").writeBytes(MEDIA.getValue("p1.jpg"))
        File(staging, "moving.txt").writeText("p1.jpg\n")
        restorer.finishInterrupted()
        assertTrue(restorer.isEmpty())

        table.failing = false
        restorer.restore(contents, export().source()) { _, _ -> }
        assertEquals(WALKED.size, table.events.size)
    }

    @Test fun aWalkStartedDuringARestoreLeavesNoStrayFiles() {
        val contents = readExport(export().source())
        val table = Table()
        val (restorer, mediaDir) = restorer(table)
        assertThrows(IllegalStateException::class.java) {
            restorer.restore(contents, export().source()) { done, _ -> if (done == 1) table.events.add(recorded(Event.WalkStarted("w2", "x")).first()) }
        }
        assertTrue(mediaDir.listFiles().orEmpty().isEmpty())
        assertEquals(1, table.events.size)
    }

    @Test fun aPathOutOfTheFolderIsRefused() {
        val sink = export().apply { files.remove("export.json") }
        sink.files["events.jsonl"] = sink.text("events.jsonl").replace("\"p1.jpg\"", "\"../p1.jpg\"").toByteArray()
        assertTrue(!readExport(sink.source()).whole)
    }

    /** Written for tools/verify/test_check_export.py, which checks the same export from outside the app. */
    @Test fun writesTheSyntheticExportForTheLaptopChecker() {
        val out = File("build/synthetic-export").apply { deleteRecursively() }
        export().files.forEach { (path, bytes) -> File(out, path).apply { parentFile!!.mkdirs() }.writeBytes(bytes) }
    }
}
