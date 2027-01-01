package io.github.chamukalabs.ekigere.reads

import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.LandState
import io.github.chamukalabs.ekigere.core.LandTag
import io.github.chamukalabs.ekigere.core.ObservationKind
import io.github.chamukalabs.ekigere.core.Recorded
import io.github.chamukalabs.ekigere.core.SuggestionSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Base64
import kotlin.math.PI
import kotlin.math.sin

class ReadsTest {
    private val fixture = Json.parseToJsonElement(
        javaClass.getResource("/reads/siglip_preprocess.json")!!.readText(),
    ).jsonObject

    @Test fun preprocessingMatchesThePythonReferenceExactly() {
        val cases = fixture["cases"]!!.jsonArray
        assertEquals(3, cases.size)
        cases.forEach { element ->
            val case = element.jsonObject
            val image = syntheticImage(case["width"]!!.jsonPrimitive.int, case["height"]!!.jsonPrimitive.int)
            val resized = resizeLikePillow(image, SIGLIP_SIZE, SIGLIP_SIZE)
            val expected = Base64.getDecoder().decode(case["resized_rgb_base64"]!!.jsonPrimitive.content)
            assertArrayEquals("resize ${image.width}x${image.height}", expected, resized.rgb)

            val tensor = siglipPixels(image)
            case["samples"]!!.jsonObject.forEach { (index, value) ->
                assertEquals(value.jsonPrimitive.float, tensor[index.toInt()], 0f)
            }
            val bytes = ByteBuffer.allocate(tensor.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            tensor.forEach { bytes.putFloat(it) }
            val sha = MessageDigest.getInstance("SHA-256").digest(bytes.array()).joinToString("") { "%02x".format(it) }
            assertEquals(case["tensor_float32_le_sha256"]!!.jsonPrimitive.content, sha)
        }
    }

    @Test fun argbIsUnpackedToRgb() {
        val image = RgbImage.fromArgb(2, 1, intArrayOf(0xFF102030.toInt(), 0xFFFFFFFF.toInt()))
        assertEquals(listOf(0x10, 0x20, 0x30, 255, 255, 255), (0 until 6).map { image.rgb[it].toInt() and 0xFF })
    }

    private fun wav(samples: ShortArray, rate: Int = SPEECH_RATE, dataSize: Int? = null): ByteArray {
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray()).putInt(36 + samples.size * 2).put("WAVE".toByteArray())
        header.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        header.put("data".toByteArray()).putInt(dataSize ?: (samples.size * 2))
        val body = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { body.putShort(it) }
        return ByteArrayOutputStream().apply { write(header.array()); write(body.array()) }.toByteArray()
    }

    @Test fun wavIsReadAsFloats() {
        val samples = wavSamples(wav(shortArrayOf(0, 16384, -32768)))
        assertArrayEquals(floatArrayOf(0f, 0.5f, -1f), samples, 0f)
    }

    @Test fun anUnfinishedHeaderUsesTheFileLength() {
        assertEquals(4, wavSamples(wav(ShortArray(4), dataSize = 0)).size)
        assertEquals(4, wavSamples(wav(ShortArray(4), dataSize = 1_000_000)).size)
    }

    @Test fun otherFormatsAreRefused() {
        assertThrows(AudioFormatException::class.java) { wavSamples(wav(ShortArray(4), rate = 44_100)) }
        assertThrows(AudioFormatException::class.java) { wavSamples("not a wav file at all".toByteArray()) }
    }

    @Test fun shortNotesAreOnePart() {
        assertEquals(listOf(0 until 100), splitAtQuiet(FloatArray(100)))
        assertTrue(splitAtQuiet(FloatArray(0)).isEmpty())
    }

    @Test fun longNotesAreCutAtTheQuietPoint() {
        val rate = SPEECH_RATE
        val total = 70 * rate
        val quietAt = 24 * rate
        val samples = FloatArray(total) { i ->
            val silent = i in quietAt until quietAt + rate / 2
            if (silent) 0f else (0.5 * sin(2 * PI * 220 * i / rate)).toFloat()
        }
        val parts = splitAtQuiet(samples)
        assertTrue(parts.all { it.last - it.first + 1 <= MAX_CHUNK_S * rate })
        assertEquals(0, parts.first().first)
        assertEquals(total - 1, parts.last().last)
        parts.zipWithNext().forEach { (a, b) -> assertEquals(a.last + 1, b.first) }
        assertTrue("cut ${parts.first().last}", parts.first().last + 1 in quietAt until quietAt + rate / 2)
    }

    private fun labels(vararg prompts: Pair<String, List<Float>>, thresholds: Map<String, Float> = emptyMap()) = Labels(
        1, "test", "abcdef0123", "pixel_values", "pooler_output", SIGLIP_SIZE, 10f, -5f,
        prompts.map { (tag, v) -> Prompt(tag, tag, v) },
        thresholds,
    )

    @Test fun tagsMustBeatOtherAndTheThreshold() {
        val l = labels(
            "thin_grass" to listOf(1f, 0f, 0f),
            "bare_soil" to listOf(0.8f, 0.6f, 0f),
            "fence" to listOf(0.6f, 0.8f, 0f),
            "erosion" to listOf(0f, 0f, 1f),
            OTHER_LABEL to listOf(0f, 1f, 0f),
            thresholds = mapOf("thin_grass" to 0.5f, "bare_soil" to 0.3f, "fence" to 0.3f, "erosion" to 0.3f),
        )
        val scores = scoreTags(l, floatArrayOf(2f, 0.5f, 0f))
        assertEquals(listOf(LandTag.THIN_GRASS, LandTag.BARE_SOIL), scores.map { it.tag })
        assertTrue(scores[0].probability > scores[1].probability)
        assertTrue(scoreTags(l, floatArrayOf(0f, 1f, 0f)).isEmpty())
    }

    @Test fun tagsWithoutAThresholdAreNeverSuggested() {
        val l = labels(
            "thin_grass" to listOf(1f, 0f, 0f),
            OTHER_LABEL to listOf(0f, 1f, 0f),
            thresholds = mapOf("bare_soil" to 0.1f),
        )
        assertTrue(scoreTags(l, floatArrayOf(1f, 0f, 0f)).isEmpty())
    }

    @Test fun labelsFileParses() {
        val text = """{"version":1,"model":"m","revision":"0123456789","input":"pixel_values","output":"pooler_output",
            "image_size":224,"logit_scale":112.6,"logit_bias":-16.7,"licence":"Apache-2.0",
            "prompts":[{"tag":"fence","text":"a fence","embedding":[0.1,0.2]}],"thresholds":{"fence":0.8}}"""
        val l = Labels.parse(text)
        assertEquals("m @0123456", l.modelName)
        assertEquals("fence", l.prompts.single().tag)
        assertEquals(0.8f, l.thresholds.getValue("fence"))
    }

    @Test fun readItemsAreSkipped() {
        val events = listOf(
            Event.Observed("p1", "w", ObservationKind.PHOTO, null, file = "p1.jpg"),
            Event.Observed("p2", "w", ObservationKind.PHOTO, null, file = "p2.jpg"),
            Event.Observed("p3", "w", ObservationKind.PHOTO, null, file = "p3.jpg"),
            Event.Observed("v1", "w", ObservationKind.VOICE, null, file = "v1.wav"),
            Event.Observed("m1", "w", ObservationKind.MARKER, null),
            Event.Suggested("tag:p1:fence", SuggestionSource.PHOTO_TAG, "", LandTag.FENCE, 0.5f, listOf("p1"), "m"),
        )
        val state = LandState.of(events.mapIndexed { i, e -> Recorded(i + 1L, i.toLong(), e) })
        assertEquals(listOf("p3"), unreadPhotos(state, setOf("p2")).map { it.id })
        assertEquals(listOf("v1"), unreadNotes(state, emptySet()).map { it.id })
    }
}
