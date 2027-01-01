package io.github.chamukalabs.ekigere.export

import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.Recorded
import kotlinx.serialization.json.Json

object EventsWriter {
    private val json = Json

    /** One JSON object per line: the whole record, nothing left out. Returns the line count. */
    fun write(out: Appendable, events: List<Recorded>): Int {
        for (r in events) {
            out.append("{\"seq\":${r.seq},\"at_ms\":${r.atMs},\"time\":\"${Fmt.utc(r.atMs)}\",\"event\":")
            out.append(json.encodeToString(Event.serializer(), r.event))
            out.append("}\n")
        }
        return events.size
    }
}
