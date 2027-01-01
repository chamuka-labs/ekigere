package io.github.chamukalabs.ekigere.export

import io.github.chamukalabs.ekigere.core.AreaStatus
import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.LandState
import io.github.chamukalabs.ekigere.core.MarkerType
import io.github.chamukalabs.ekigere.core.MeasureMethod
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
        assertTrue(after.getValue("geo.outline/a").first > before.getValue("geo.outline/a").first)
    }
}
