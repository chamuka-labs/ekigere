package io.github.chamukalabs.ekigere.export

import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.LatLon
import io.github.chamukalabs.ekigere.core.LandTag
import io.github.chamukalabs.ekigere.core.MarkerType
import io.github.chamukalabs.ekigere.core.OutlineMethod
import io.github.chamukalabs.ekigere.core.Verdict
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.util.Locale

class WritersTest {
    private val walkEvents = arrayOf(Event.WalkStarted(WALK, "tablet"), Event.WalkEnded(WALK))
    private val points = listOf(
        fix(0, 0.5, 0.7, altitude = 1150.5),
        fix(10, 0.5001, 0.7001),
        fix(20, 0.5002, 0.7002),
        fix(80, 0.51, 0.71),
        fix(90, 0.5101, 0.7101),
    )
    private val track = { _: String -> points }

    private fun features(text: String): List<JsonObject> =
        Json.parseToJsonElement(text).jsonObject["features"]!!.jsonArray.map { it.jsonObject }

    private fun props(f: JsonObject) = f["properties"]!!.jsonObject

    private fun kind(f: JsonObject) = props(f)["kind"]!!.jsonPrimitive.content

    @Test fun gpxGoldenForOneShortWalk() {
        val state = stateOf(*walkEvents)
        val text = render { GpxWriter.write(it, state, { _ -> points.take(2) }, "Ekigere test") }
        val expected = """<?xml version="1.0" encoding="UTF-8"?>
<gpx version="1.1" creator="Ekigere test" xmlns="http://www.topografix.com/GPX/1/1" xmlns:ekg="https://ekigere.invalid/gpx/1">
<trk><name>Walk 2025-12-29 12:20:00</name>
<trkseg>
<trkpt lat="0.5" lon="0.7"><ele>1150.5</ele><time>2025-12-29T09:20:00.000Z</time><extensions><ekg:accuracy>3.25</ekg:accuracy></extensions></trkpt>
<trkpt lat="0.5001" lon="0.7001"><time>2025-12-29T09:20:10.000Z</time><extensions><ekg:accuracy>3.25</ekg:accuracy></extensions></trkpt>
</trkseg>
</trk>
</gpx>
"""
        assertEquals(expected, text)
    }

    @Test fun gpxSplitsSegmentsAndKeepsMarkersAsWaypointsBeforeTracks() {
        val state = stateOf(*walkEvents, marker("m1", MarkerType.GATE, "Gate <A> & \"B\""), photo("p1"))
        val text = render { assertEquals(5, GpxWriter.write(it, state, track, "x")) }
        val doc = xml(text)
        assertEquals(2, doc.getElementsByTagName("trkseg").length)
        assertEquals(1, doc.getElementsByTagName("wpt").length)
        assertEquals("Gate <A> & \"B\"", doc.getElementsByTagName("name").item(0).textContent)
        assertTrue(text.indexOf("<wpt") < text.indexOf("<trk>"))
        assertEquals(3, (doc.getElementsByTagName("trkseg").item(0) as Element).getElementsByTagName("trkpt").length)
    }

    @Test fun gpxOfEmptyStateIsValidXml() {
        val doc = xml(render { GpxWriter.write(it, stateOf(), { _ -> emptyList() }, "x") })
        assertEquals("gpx", doc.documentElement.tagName)
        assertEquals(0, doc.getElementsByTagName("trk").length)
    }

    @Test fun gapExactlyThirtySecondsStaysInOneSegment() {
        val line = listOf(fix(0, 0.5, 0.7), fix(30, 0.5, 0.7001), fix(61, 0.5, 0.7002))
        assertEquals(listOf(2, 1), trackSegments(line).map { it.size }.toList())
    }

    @Test fun geojsonHasLonLatOrderAndAllFeatureKinds() {
        val state = stateOf(
            *walkEvents,
            photo("p1", pos(0.5, 0.7, 6f, age = 700)),
            photo("p2", position = null),
            outline("pd1", SQUARE_CCW),
            suggestion("s1"),
            suggestion("s2"),
            Event.Decided("s2", Verdict.REJECTED),
            suggestion("s3"),
            Event.Decided("s3", Verdict.ACCEPTED),
            Event.Annotated("p1", "Dry & thin", setOf(LandTag.THIN_GRASS)),
        )
        val all = features(render { GeoJsonWriter.writeLand(it, state, track) })
        assertEquals(listOf("track", "photo", "area", "suggestion", "suggestion"), all.map(::kind))
        val line = all[0]["geometry"]!!.jsonObject
        assertEquals("MultiLineString", line["type"]!!.jsonPrimitive.content)
        val first = line["coordinates"]!!.jsonArray[0].jsonArray[0].jsonArray
        assertEquals(0.7, first[0].jsonPrimitive.doubleOrNull!!, 0.0)
        assertEquals(0.5, first[1].jsonPrimitive.doubleOrNull!!, 0.0)
        val photo = props(all[1])
        assertEquals("6", photo["accuracy_m"]!!.jsonPrimitive.content)
        assertEquals("700", photo["age_ms"]!!.jsonPrimitive.content)
        assertEquals(91.25, photo["heading_deg"]!!.jsonPrimitive.doubleOrNull!!, 0.051)
        assertEquals("phone_gps", photo["source"]!!.jsonPrimitive.content)
        assertEquals("media/p1.jpg", photo["file"]!!.jsonPrimitive.content)
        assertEquals("thin_grass", photo["tags"]!!.jsonArray.single().jsonPrimitive.content)
        assertEquals(UNCONFIRMED_LABEL, props(all[3])["status"]!!.jsonPrimitive.content)
        assertEquals("accepted", props(all[4])["status"]!!.jsonPrimitive.content)
    }

    @Test fun areaRingIsClosedAndCounterClockwiseWhateverTheInputOrder() {
        for (input in listOf(SQUARE_CCW, SQUARE_CCW.reversed(), SQUARE_CCW + SQUARE_CCW.first())) {
            val state = stateOf(outline("pd1", input))
            val f = features(render { GeoJsonWriter.writeLand(it, state, track) }).single()
            val ring = f["geometry"]!!.jsonObject["coordinates"]!!.jsonArray[0].jsonArray.map {
                LatLon(it.jsonArray[1].jsonPrimitive.doubleOrNull!!, it.jsonArray[0].jsonPrimitive.doubleOrNull!!)
            }
            assertEquals(5, ring.size)
            assertEquals(ring.first(), ring.last())
            val twiceArea = (0 until ring.size - 1).sumOf { ring[it].lon * ring[it + 1].lat - ring[it + 1].lon * ring[it].lat }
            assertTrue(twiceArea > 0)
        }
    }

    @Test fun drawnOutlineSaysDrawnAndTooSmallOutlinesAreSkipped() {
        val state = stateOf(
            outline("big", SQUARE_CCW, OutlineMethod.DRAWN),
            outline("tiny", listOf(LatLon(0.5, 0.7), LatLon(0.5, 30.6))),
        )
        val all = features(render { GeoJsonWriter.writeLand(it, state, track) })
        assertEquals(1, all.size)
        assertEquals("drawn", props(all.single())["source"]!!.jsonPrimitive.content)
    }

    @Test fun everyAreaVersionIsKept() {
        val bigger = SQUARE_CCW.map { LatLon(it.lat * 1.01, it.lon) }
        val state = stateOf(outline("pd1", SQUARE_CCW), outline("pd1", bigger))
        val all = features(render { GeoJsonWriter.writeVersions(it, state) })
        assertEquals(listOf("1", "2"), all.map { props(it)["version"]!!.jsonPrimitive.content })
        val current = features(render { GeoJsonWriter.writeLand(it, state, track) })
        assertEquals("2", props(current.single())["version"]!!.jsonPrimitive.content)
    }

    @Test fun emptyStateGivesValidEmptyCollections() {
        val land = Json.parseToJsonElement(render { GeoJsonWriter.writeLand(it, stateOf(), track) }).jsonObject
        assertEquals(JsonArray(emptyList()), land["features"])
        val versions = render { GeoJsonWriter.writeVersions(it, stateOf()) }
        assertEquals(0, features(versions).size)
    }

    @Test fun kmlParsesEscapesAndPutsAvoidFirst() {
        val nasty = "Fence & <gate> \"two\"\nline 2 \uD83D\uDC04"
        val state = stateOf(
            *walkEvents,
            marker("m1", MarkerType.GATE, "Gate"),
            marker("m2", MarkerType.AVOID, "Bull"),
            photo("p1"),
            Event.Annotated("p1", nasty, setOf(LandTag.FENCE)),
            outline("pd1", SQUARE_CCW.reversed()),
            suggestion("s1"),
        )
        val doc = xml(render { KmlWriter.write(it, state, track) })
        val folders = doc.getElementsByTagName("Folder")
        val names = (0 until folders.length).map { (folders.item(it) as Element).getElementsByTagName("name").item(0).textContent }
        assertEquals(listOf("Avoid", "Walks", "Markers", "Photos", "Voice notes", "Areas", "Suggestions"), names)
        val avoid = folders.item(0) as Element
        assertEquals("Bull", avoid.getElementsByTagName("name").item(1).textContent)
        val photoNote = (folders.item(3) as Element).getElementsByTagName("description").item(0).textContent
        assertTrue(photoNote.startsWith(nasty))
        assertEquals(2, doc.getElementsByTagName("LineString").length)
        assertTrue(doc.getElementsByTagName("Polygon").length == 1)
        assertTrue(doc.documentElement.textContent.contains(UNCONFIRMED_LABEL.replaceFirstChar { c -> c.uppercase() }))
    }

    @Test fun xmlEscapeDropsIllegalControlCharacters() {
        assertEquals("a&amp;b", Xml.escape("a&b\u0001"))
        xml("<a>" + Xml.escape("x\u0000y\u000B<&>") + "</a>")
    }

    @Test fun csvQuotesAndNeutralisesFormulas() {
        val state = stateOf(
            photo("p1"),
            Event.Annotated("p1", "=HYPERLINK(\"x\"), a,b\nc", setOf(LandTag.FENCE)),
            marker("m1", MarkerType.OTHER, name = "@cmd"),
            marker("m2", MarkerType.OTHER, name = "-5 posts"),
            photo("p2", position = null, file = null),
        )
        val text = render { assertEquals(4, CsvWriter.writeObservations(it, state)) }
        assertTrue(text.contains("\"'=HYPERLINK(\"\"x\"\"), a,b\nc\""))
        assertTrue(text.contains(",'@cmd,"))
        assertTrue(text.contains(",'-5 posts,"))
        assertTrue(text.lines().first().endsWith("\r") || text.startsWith("id,walk_id"))
        val noPosition = text.split("\r\n").first { it.startsWith("p2,") }
        assertTrue(noPosition.contains(",false,,,"))
    }

    @Test fun csvNumbersKeepNegativeSignsAndDots() {
        val state = stateOf(*walkEvents)
        val text = render { CsvWriter.writeTrack(it, state) { _ -> listOf(fix(0, -0.5, -0.7)) } }
        assertTrue(text.contains(",-0.5,-0.7,3.25,"))
    }

    @Test fun numbersUseADotWhateverTheLocale() = withLocale(Locale.GERMANY) {
        val state = stateOf(*walkEvents, photo("p1", pos(0.5123456, 0.7, 6.5f, altitude = 1150.25)), outline("pd1", SQUARE_CCW))
        val outputs = listOf(
            render { GpxWriter.write(it, state, track, "x") },
            render { GeoJsonWriter.writeLand(it, state, track) },
            render { KmlWriter.write(it, state, track) },
            render { CsvWriter.writeObservations(it, state) },
            render { CsvWriter.writeTrack(it, state, track) },
        )
        outputs.forEach { assertFalse(it.contains("0,5123456")) }
        outputs.slice(1..3).forEach { assertTrue(it.contains("0.5123456")) }
        assertTrue(outputs[4].contains(",0.5001,0.7001,"))
        assertTrue(outputs[0].contains("lat=\"0.5001\" lon=\"0.7001\""))
        assertEquals("1150.25", Fmt.decimal(1150.25, 2))
        assertEquals("0", Fmt.decimal(-0.0001, 2))
        assertNull(Fmt.decimalOrNull(Double.NaN, 2))
    }

    @Test fun eventsLinesParseAndKeepSequence() {
        val events = recorded(*walkEvents, photo("p1"), Event.Annotated("p1", "line\nbreak \uD83D\uDC04", emptySet()))
        val text = render { assertEquals(4, EventsWriter.write(it, events)) }
        val lines = text.trimEnd().split("\n")
        assertEquals(4, lines.size)
        val last = Json.parseToJsonElement(lines.last()).jsonObject
        assertEquals("4", last["seq"]!!.jsonPrimitive.content)
        assertEquals("annotated", last["event"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("line\nbreak \uD83D\uDC04", last["event"]!!.jsonObject["note"]!!.jsonPrimitive.content)
        assertTrue(last["time"] is JsonPrimitive)
    }
}
