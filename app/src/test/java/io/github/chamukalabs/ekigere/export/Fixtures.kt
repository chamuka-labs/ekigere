package io.github.chamukalabs.ekigere.export

import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.LandState
import io.github.chamukalabs.ekigere.core.LandTag
import io.github.chamukalabs.ekigere.core.LatLon
import io.github.chamukalabs.ekigere.core.MarkerType
import io.github.chamukalabs.ekigere.core.ObservationKind
import io.github.chamukalabs.ekigere.core.OutlineMethod
import io.github.chamukalabs.ekigere.core.Position
import io.github.chamukalabs.ekigere.core.Recorded
import io.github.chamukalabs.ekigere.core.SuggestionSource
import io.github.chamukalabs.ekigere.core.TrackPoint
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Document

const val T0 = 1_767_000_000_000L
const val WALK = "walk-1"

fun pos(lat: Double = 0.5, lon: Double = 0.7, accuracy: Float = 4.5f, altitude: Double? = null, age: Long = 0) =
    Position(lat, lon, accuracy, altitude, age)

fun fix(secondsFromStart: Int, lat: Double, lon: Double, altitude: Double? = null) =
    TrackPoint(WALK, pos(lat, lon, 3.25f, altitude), T0 + secondsFromStart * 1000L, speedMps = 1.5f)

fun stateOf(vararg events: Event): LandState =
    LandState.of(events.mapIndexed { i, e -> Recorded(i + 1L, T0 + i * 1000L, e) })

fun recorded(vararg events: Event): List<Recorded> = events.mapIndexed { i, e -> Recorded(i + 1L, T0 + i * 1000L, e) }

val SQUARE_CCW = listOf(LatLon(0.5, 0.7), LatLon(0.5, 0.701), LatLon(0.501, 0.701), LatLon(0.501, 0.7))

fun marker(id: String, type: MarkerType, name: String? = null, position: Position? = pos()) =
    Event.Observed(id, WALK, ObservationKind.MARKER, position, marker = type, name = name)

fun photo(id: String, position: Position? = pos(), file: String? = "$id.jpg") =
    Event.Observed(id, WALK, ObservationKind.PHOTO, position, headingDeg = 91.25f, file = file)

fun outline(id: String, points: List<LatLon>, method: OutlineMethod = OutlineMethod.WALKED) =
    Event.AreaOutlined(id, method, points, accuracyM = 5f)

fun suggestion(id: String, at: LatLon? = LatLon(0.5002, 0.7002)) =
    Event.Suggested(id, SuggestionSource.PHOTO_TAG, "Thin grass here", LandTag.THIN_GRASS, 0.8f, listOf("p1"), "test-model", at)

fun xml(text: String): Document {
    val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
    return factory.newDocumentBuilder().parse(ByteArrayInputStream(text.toByteArray(Charsets.UTF_8)))
}

inline fun <T> withLocale(locale: Locale, block: () -> T): T {
    val saved = Locale.getDefault()
    Locale.setDefault(locale)
    try {
        return block()
    } finally {
        Locale.setDefault(saved)
    }
}

fun render(write: (Appendable) -> Unit): String = StringBuilder().also(write).toString()

class MemorySink(private val failOnCreate: String? = null, private val corruptCopies: Boolean = false) : ExportSink {
    val files = LinkedHashMap<String, ByteArray>()
    var published = false
    var discarded = false

    override fun create(path: String): OutputStream {
        if (path == failOnCreate) error("disk full")
        return object : ByteArrayOutputStream() {
            override fun close() {
                super.close()
                files[path] = if (corruptCopies && path.startsWith("media/") && !path.endsWith(".csv")) byteArrayOf(0) else toByteArray()
            }
        }
    }

    override fun read(path: String): InputStream = ByteArrayInputStream(files.getValue(path))

    override fun publish() { published = true }

    override fun discard() { discarded = true; files.clear() }

    fun text(path: String) = files.getValue(path).toString(Charsets.UTF_8)
}
