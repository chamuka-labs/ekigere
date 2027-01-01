package io.github.chamukalabs.ekigere

import io.github.chamukalabs.ekigere.core.AreaStatus
import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.LandState
import io.github.chamukalabs.ekigere.core.Recorded
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Records written by the first version, word for word. They must open for ever. */
class StoredNamesTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val firstVersion = listOf(
        """{"type":"walk_started","walkId":"w","device":"tablet"}""",
        """{"type":"observed","id":"p","walkId":null,"kind":"photo","position":{"lat":0.5,"lon":0.7,"accuracyM":3.0},"headingDeg":91.0,"file":"p.jpg"}""",
        """{"type":"observed","id":"m","walkId":"w","kind":"marker","position":null,"marker":"corner","name":"PD-01"}""",
        """{"type":"paddock_outlined","paddockId":"a","method":"walked","outline":[{"lat":0.5,"lon":0.7},{"lat":0.5,"lon":0.701},{"lat":0.501,"lon":0.701}],"accuracyM":4.0}""",
        """{"type":"paddock_described","paddockId":"a","name":"North","status":"planned"}""",
        """{"type":"paddock_outlined","paddockId":"b","method":"drawn","outline":[{"lat":0.5,"lon":0.7}]}""",
        """{"type":"paddock_removed","paddockId":"b"}""",
    )

    @Test fun theFirstVersionsRecordsStillOpen() {
        val events = firstVersion.mapIndexed { i, line -> Recorded(i + 1L, i.toLong(), json.decodeFromString<Event>(line)) }
        val state = LandState.of(events)
        assertEquals("North", state.areas.getValue("a").name)
        assertEquals(AreaStatus.PLANNED, state.areas.getValue("a").status)
        assertEquals(3, state.areas.getValue("a").current.outline.size)
        assertNull(state.areas["b"])
        assertEquals(91f, state.observations.getValue("p").headingDeg)
        assertEquals("PD-01", state.observations.getValue("m").name)
    }
}
