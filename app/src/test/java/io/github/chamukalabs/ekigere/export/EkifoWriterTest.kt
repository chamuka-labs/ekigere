package io.github.chamukalabs.ekigere.export

import io.github.chamukalabs.ekigere.core.AreaStatus
import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.LandState
import io.github.chamukalabs.ekigere.core.MarkerType
import io.github.chamukalabs.ekigere.core.MeasureMethod
import io.github.chamukalabs.ekigere.core.ObservationKind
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
