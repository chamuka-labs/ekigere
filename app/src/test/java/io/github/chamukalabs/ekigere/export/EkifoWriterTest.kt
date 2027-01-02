package io.github.chamukalabs.ekigere.export

import io.github.chamukalabs.ekigere.core.AreaStatus
import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.LandState
import io.github.chamukalabs.ekigere.core.LandTag
import io.github.chamukalabs.ekigere.core.MarkerType
import io.github.chamukalabs.ekigere.core.MeasureMethod
import io.github.chamukalabs.ekigere.core.ObservationKind
import io.github.chamukalabs.ekigere.core.SuggestionSource
import io.github.chamukalabs.ekigere.core.Verdict
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EkifoWriterTest {
    private val base = arrayOf(
        outline("a", SQUARE_CCW),
        Event.AreaDescribed("a", "Shed \"one\"\n", AreaStatus.PLANNED),
        photo("p", pos(0.5002, 0.7002)),
        marker("m", MarkerType.GATE, "GATE-01", pos(0.5001, 0.7001)),
        Event.Measured("t", "long wall", 6.5, MeasureMethod.TAPE, "a"),
    )

    private fun lines(vararg events: Event): List<JsonObject> {
        val recorded = recorded(*events)
        val text = render { EkifoWriter(LandState.of(recorded), recorded, "test", T0).write(it) }
        return text.trim().lines().map { Json.parseToJsonElement(it).jsonObject }
    }

    private fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content

    @Test fun aPhotoSetKeepsItsPhotosAndMeasurements() {
        val all = lines(
            Event.PhotoSetStarted("s", "Shelf"),
            Event.Observed("p", null, ObservationKind.PHOTO, null, file = "p.jpg", photoSetId = "s"),
            Event.Measured("t", "height", 1.8, MeasureMethod.TAPE, photoSetId = "s"),
        )
        assertTrue(all.any { it.text("record_key") == "link.part_of/p" })
        assertTrue(all.any { it.text("record_key").startsWith("measurement.") })
    }

    /** The digest Ekifo itself publishes for this payload in its small-farm fixture. */
    @Test fun hashesLikeEkifo() {
        val payload = mapOf(
            "structure" to mapOf("registered_source_id" to "src:registry", "monitored" to false, "heartbeat_timeout_us" to null),
            "content" to mapOf("label" to "Fixture registry"),
        )
        assertEquals("sha256:258f348c706ab4c2ed5a5f2c11778b7a5e1fee4ebcfa2eeb4052883dc8d19217", Canonical.hash(payload))
    }

    @Test fun listsPlacesPhotosAndHowTheyBelong() {
        val all = lines(*base)
        assertEquals("source.registered", all.first().text("event_type"))
        assertEquals(all.size, all.map { it.text("record_key") }.distinct().size)
        val links = all.filter { it.text("event_type") == "relation.added" }.map { it.getValue("payload").jsonObject.getValue("structure").jsonObject.text("predicate") }
        assertEquals(listOf("contains", "references"), links.sorted())
        assertTrue(all.any { it.text("record_key").startsWith("geo.outline/") })
    }

    private fun transcript(id: String) =
        Event.Suggested(id, SuggestionSource.TRANSCRIPT, "the gate is broken", evidence = listOf("v"), model = "test-model")

    private fun List<JsonObject>.record(key: String) = firstOrNull { it.text("record_key") == key }

    private fun JsonObject.value() = getValue("payload").jsonObject.getValue("content").jsonObject.getValue("value")

    @Test fun onlyWordsTheOwnerStoodBehindGoToEkifo() {
        val voice = Event.Observed("v", null, ObservationKind.VOICE, pos(), file = "v.wav")
        val waiting = lines(voice, transcript("t"))
        assertEquals(null, waiting.record("note.transcript/v"))
        assertEquals(null, lines(voice, transcript("t"), Event.Decided("t", Verdict.REJECTED)).record("note.transcript/v"))

        val accepted = lines(voice, transcript("t"), Event.Decided("t", Verdict.ACCEPTED)).record("note.transcript/v")!!
        assertEquals("the gate is broken", accepted.value().jsonObject.text("text"))
        assertEquals("test-model", accepted.value().jsonObject.text("model"))

        val corrected = lines(
            voice, transcript("t"), Event.Decided("t", Verdict.ACCEPTED),
            Event.Decided("t", Verdict.CORRECTED, correctedText = "the gate is fixed"),
        ).record("note.transcript/v")!!
        assertEquals("the gate is fixed", corrected.value().jsonObject.text("text"))
        assertTrue(corrected.getValue("record_rev").jsonPrimitive.long > accepted.getValue("record_rev").jsonPrimitive.long)
    }

    @Test fun aCorrectedPhotoTagGoesAsCorrectedAndKeepsTheOwnersOwnTagsApart() {
        val tag = Event.Suggested("g", SuggestionSource.PHOTO_TAG, "maybe thin grass", LandTag.THIN_GRASS, 0.8f, listOf("p"), "test-model")
        val all = lines(
            photo("p", pos()), Event.Annotated("p", "", setOf(LandTag.FENCE)), tag,
            Event.Decided("g", Verdict.CORRECTED, correctedTag = LandTag.BARE_SOIL),
        )
        assertEquals("[\"bare_soil\"]", all.record("note.confirmed_tags/p")!!.value().toString())
        assertEquals("[\"fence\"]", all.record("note.tags/p")!!.value().toString())
    }

    @Test fun aCopiedFileIsNamedByItsHash() {
        val recorded = recorded(photo("p", pos()))
        val text = render { EkifoWriter(LandState.of(recorded), recorded, "test", T0, mapOf("p.jpg" to "ab12")).write(it) }
        assertTrue(text.contains("\"record_key\":\"artifact.sha256/p\""))
        assertTrue(text.contains("\"value\":\"ab12\""))
    }

    /** Ekifo replaces a link only when the same key comes with a higher revision; otherwise a moved marker is in two areas. */
    @Test fun aMovedMarkerKeepsItsLinkKeyUnderANewerRevision() {
        val inA = lines(*base, outline("b", SQUARE_CCW.map { it.copy(lat = it.lat + 0.01) }))
        val inB = lines(*base, outline("b", SQUARE_CCW.map { it.copy(lat = it.lat + 0.01) }), Event.AreaChosen("m", "b"))
        val before = inA.record("link.contains/m")!!
        val after = inB.record("link.contains/m")!!
        assertTrue(before.text("content_hash") != after.text("content_hash"))
        assertTrue(after.getValue("record_rev").jsonPrimitive.long > before.getValue("record_rev").jsonPrimitive.long)
    }

    private fun JsonObject.structure(name: String) = getValue("payload").jsonObject.getValue("structure").jsonObject.text(name)

    private fun JsonObject.revision() = getValue("record_rev").jsonPrimitive.long

    @Test fun aPlannedAreaIsNotSentAsSomethingThatExists() {
        val place = arrayOf(outline("a", SQUARE_CCW), marker("m", MarkerType.GATE, "GATE-01", pos(0.5001, 0.7001)))
        fun described(status: AreaStatus) = Event.AreaDescribed("a", "Shed", status)
        val keys = listOf("geo.outline/a", "geo.area/a", "link.contains/m")

        val unsaid = lines(*place)
        val plan = lines(*place, described(AreaStatus.PLANNED))
        val built = lines(*place, described(AreaStatus.PLANNED), described(AreaStatus.BUILT))
        keys.forEach { key ->
            assertTrue(key, unsaid.record(key)!!.structure("epistemic_kind") != "intended")
            assertEquals(key, "intended", plan.record(key)!!.structure("epistemic_kind"))
            assertTrue(key, built.record(key)!!.structure("epistemic_kind") != "intended")
            assertTrue("$key must be newer", plan.record(key)!!.revision() > unsaid.record(key)!!.revision())
            assertTrue("$key must be newer", built.record(key)!!.revision() > plan.record(key)!!.revision())
        }
        assertEquals("reported", plan.record("place.status/a")!!.structure("epistemic_kind"))
        // A new name leaves the outline alone.
        val renamed = lines(*place, described(AreaStatus.PLANNED), Event.AreaDescribed("a", "Store", AreaStatus.PLANNED))
        assertEquals(plan.record("geo.outline/a")!!.revision(), renamed.record("geo.outline/a")!!.revision())
    }

    @Test fun anUnchangedRecordIsTheSameAndAChangedOneHasANewRevision() {
        fun byKey(all: List<JsonObject>) = all.associate { it.text("record_key") to (it.getValue("record_rev").jsonPrimitive.long to it.text("content_hash")) }
        val before = byKey(lines(*base))
        val after = byKey(lines(*base, outline("a", SQUARE_CCW.map { it.copy(lat = it.lat + 0.0001) })))
        before.forEach { (key, old) ->
            val new = after.getValue(key)
            assertTrue("$key changed under its old revision", new.second == old.second || new.first > old.first)
        }
        assertEquals(before["geo.position/p"], after["geo.position/p"])
        val noted = byKey(lines(*base, Event.Annotated("p", "Loose post", emptySet())))
        assertEquals("A note leaves the reading alone", before["geo.position/p"], noted["geo.position/p"])
        assertTrue("An old export must look old", noted.getValue("records.events/records").first > before.getValue("records.events/records").first)
        assertTrue(after.getValue("geo.outline/a").first > before.getValue("geo.outline/a").first)
    }
}
