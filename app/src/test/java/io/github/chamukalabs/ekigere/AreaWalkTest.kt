package io.github.chamukalabs.ekigere

import io.github.chamukalabs.ekigere.core.Closing
import io.github.chamukalabs.ekigere.core.DraftFile
import io.github.chamukalabs.ekigere.core.LatLon
import io.github.chamukalabs.ekigere.core.OutlineMethod
import io.github.chamukalabs.ekigere.core.AreaDraft
import io.github.chamukalabs.ekigere.core.AreaWalk
import io.github.chamukalabs.ekigere.core.Position
import io.github.chamukalabs.ekigere.core.TrackPoint
import io.github.chamukalabs.ekigere.ui.map.LandPackReader
import io.github.chamukalabs.ekigere.ui.map.MapGeometry
import io.github.chamukalabs.ekigere.ui.map.MapStyle
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class AreaWalkTest {
    private val step = 0.0005
    private val corners = listOf(LatLon(0.5, 0.7), LatLon(0.5, 0.701), LatLon(0.501, 0.701), LatLon(0.501, 0.7))

    private fun fix(p: LatLon, accuracy: Float = 5f) = Position(p.lat, p.lon, accuracy)

    /** A walk round the square, with a point every 55 m or so along each side. */
    private fun walkedSquare(): AreaDraft {
        val ring = corners + corners.first()
        val path = ring.zipWithNext().flatMap { (a, b) -> listOf(a, LatLon((a.lat + b.lat) / 2, (a.lon + b.lon) / 2)) }
        return (path + corners.first()).fold(AreaDraft("p", OutlineMethod.WALKED)) { d, p -> d.withFix(fix(p)) }
    }

    @Test fun roughFixesAreNotUsed() {
        val draft = AreaDraft("p", OutlineMethod.WALKED).withFix(fix(corners[0], 15.1f))
        assertTrue(draft.points.isEmpty())
        assertNull(draft.withCorner(fix(corners[0], 20f)))
        assertEquals(1, draft.withFix(fix(corners[0], 15f)).points.size)
    }

    @Test fun standingStillAddsNothing() {
        val one = AreaDraft("p", OutlineMethod.WALKED).withFix(fix(corners[0]))
        assertSame(one, one.withFix(fix(LatLon(0.5 + 0.000001, 0.7))))
    }

    @Test fun closingNeedsThreePoints() {
        val two = AreaDraft("p", OutlineMethod.DRAWN).withDrawnCorner(corners[0]).withDrawnCorner(corners[1])
        assertTrue(two.close() is Closing.Rejected)
        val three = two.withDrawnCorner(corners[2]).close()
        assertTrue(three is Closing.Ready)
    }

    @Test fun walkedTrackIsSimplifiedAndClosedLoopGivesNoWarning() {
        val ready = walkedSquare().close() as Closing.Ready
        assertEquals(corners, ready.outline)
        assertNull(ready.warning)
        assertEquals(5f, ready.accuracyM)
    }

    @Test fun openEndWarnsButStillCloses() {
        val draft = corners.fold(AreaDraft("p", OutlineMethod.WALKED)) { d, p -> d.withFix(fix(p)) }
        val ready = draft.close() as Closing.Ready
        assertNotNull(ready.warning)
    }

    @Test fun cornersAreKeptExactlyEvenWhenNearlyStraight() {
        val nearlyStraight = LatLon(0.5 + 0.000005, 0.7 + step)
        val draft = AreaDraft("p", OutlineMethod.WALKED)
            .withFix(fix(corners[0]))
            .withCorner(fix(nearlyStraight))!!
            .withFix(fix(corners[1]))
            .withFix(fix(corners[2]))
            .withFix(fix(corners[3]))
        val outline = AreaWalk.outlineOf(draft)
        assertTrue(nearlyStraight in outline)
        val withoutCorner = draft.copy(points = draft.points.map { it.copy(corner = false) })
        assertFalse(nearlyStraight in AreaWalk.outlineOf(withoutCorner))
    }

    @Test fun selfCrossingIsRejected() {
        val bowtie = listOf(corners[0], corners[2], corners[1], corners[3])
        assertTrue(AreaWalk.selfCrossing(bowtie))
        assertFalse(AreaWalk.selfCrossing(corners))
        val draft = bowtie.fold(AreaDraft("p", OutlineMethod.DRAWN)) { d, p -> d.withDrawnCorner(p) }
        assertTrue(draft.close() is Closing.Rejected)
    }

    @Test fun undoDropsTheLastPoint() {
        val draft = corners.fold(AreaDraft("p", OutlineMethod.DRAWN)) { d, p -> d.withDrawnCorner(p) }
        assertEquals(corners.dropLast(1), draft.undo().line)
    }

    @Test fun draftSurvivesAKill() {
        val dir = Files.createTempDirectory("draft").toFile()
        val draft = walkedSquare().copy(redraw = true)
        DraftFile(dir).save(draft)
        val restored = DraftFile(dir).load()
        assertEquals(draft, restored)
        assertFalse(dir.resolve("area-draft.json.tmp").exists())
        DraftFile(dir).clear()
        assertNull(DraftFile(dir).load())
    }

    @Test fun brokenDraftFileReadsAsNone() {
        val dir = Files.createTempDirectory("draft").toFile()
        dir.resolve("area-draft.json").writeText("{\"areaId\":")
        assertNull(DraftFile(dir).load())
    }

    @Test fun trackBreaksOnGapsAndSkipsRoughPoints() {
        val points = listOf(0L to 5f, 1_000L to 5f, 2_000L to 50f, 3_000L to 5f, 40_000L to 5f, 41_000L to 5f)
            .mapIndexed { i, (t, acc) -> TrackPoint("w", Position(0.5 + i * 0.0001, 0.7, acc), t) }
        val runs = MapGeometry.trackRuns(points)
        assertEquals(listOf(3, 2), runs.map { it.size })
    }

    @Test fun partialLandPackKeepsWhatIsValid() {
        val dir = Files.createTempDirectory("pack").toFile()
        dir.resolve("landpack.json").writeText(
            """{"name":"Test","center":[0.7,0.5],"images":[{"id":"x","file":"missing.jpg","corners":[[0.7,0.5]]}],""" +
                """"outline":{"file":"outline.geojson"},"points":"points.geojson"}""",
        )
        dir.resolve("outline.geojson").writeText("not json")
        dir.resolve("points.geojson").writeText(
            """{"type":"FeatureCollection","features":[{"type":"Feature","geometry":{"type":"Point","coordinates":[0.7,0.5]},"properties":{"name":"Gate"}},{"geometry":null}]}""",
        )
        val pack = LandPackReader.read(dir)!!
        assertEquals(LatLon(0.5, 0.7), pack.center)
        assertTrue(pack.images.isEmpty())
        assertTrue(pack.outline.isEmpty())
        assertEquals(listOf("Gate"), pack.points.map { it.name })
        assertNull(LandPackReader.read(Files.createTempDirectory("none").toFile()))
    }

    @Test fun mapStyleIsValidJsonWithAvoidOnTop() {
        val style = Json.parseToJsonElement(MapStyle.json()).jsonObject
        val ids = style.getValue("layers").jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content }
        assertEquals("avoid-points", ids.last())
        assertFalse(MapStyle.json().contains("glyphs") || MapStyle.json().contains("http"))
    }

    @Test fun geoJsonIsValidJson() {
        val text = MapGeometry.collection(listOf(MapGeometry.feature(MapGeometry.polygon(corners), mapOf("name" to "A \"quoted\"\nname"))))
        Json.parseToJsonElement(text)
    }
}
