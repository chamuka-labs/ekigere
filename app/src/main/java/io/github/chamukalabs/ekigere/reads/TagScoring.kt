package io.github.chamukalabs.ekigere.reads

import io.github.chamukalabs.ekigere.core.LandTag
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.exp
import kotlin.math.sqrt

const val MAX_TAGS_PER_PHOTO = 2
const val OTHER_LABEL = "other"

@Serializable
data class Prompt(val tag: String, val text: String, val embedding: List<Float>)

/** siglip2/labels.json, written by tools/models/prepare.py. */
@Serializable
data class Labels(
    val version: Int,
    val model: String,
    val revision: String,
    val input: String,
    val output: String,
    @SerialName("image_size") val imageSize: Int,
    @SerialName("logit_scale") val logitScale: Float,
    @SerialName("logit_bias") val logitBias: Float,
    val prompts: List<Prompt>,
    /** Softmax probability a tag needs. A tag with no entry is never suggested. */
    val thresholds: Map<String, Float> = emptyMap(),
    /** What the model gave on the laptop for [checkImage]. */
    @SerialName("check_embedding") val checkEmbedding: List<Float> = emptyList(),
) {
    val modelName get() = "$model @${revision.take(REVISION_CHARS)}"

    companion object {
        private const val REVISION_CHARS = 7
        private val json = Json { ignoreUnknownKeys = true }
        fun parse(text: String): Labels = json.decodeFromString(serializer(), text)
    }
}

data class TagScore(val tag: LandTag, val probability: Float)

private val tagsBySerialName = LandTag.entries.associateBy { tag ->
    LandTag.serializer().descriptor.getElementName(tag.ordinal)
}

/** The same formula is in tools/models/prepare.py, so only its embedding has to be shipped. */
fun checkImage(): RgbImage {
    val rgb = ByteArray(SIGLIP_SIZE * SIGLIP_SIZE * 3) { i ->
        val x = i / 3 % SIGLIP_SIZE
        val y = i / 3 / SIGLIP_SIZE
        ((x * 31 + y * 17 + i % 3 * 101) xor (x * y)).toByte()
    }
    return RgbImage(SIGLIP_SIZE, SIGLIP_SIZE, rgb)
}

fun cosine(a: FloatArray, b: FloatArray): Float {
    val x = normalized(a)
    val y = normalized(b)
    return x.indices.sumOf { x[it].toDouble() * y[it] }.toFloat()
}

fun normalized(v: FloatArray): FloatArray {
    val norm = sqrt(v.sumOf { it.toDouble() * it }).toFloat()
    return if (norm == 0f) v else FloatArray(v.size) { v[it] / norm }
}

/** A tag is kept when its softmax share over all tags and "other" clears its own threshold; best first, at most two. */
fun scoreTags(labels: Labels, imageEmbedding: FloatArray): List<TagScore> {
    val image = normalized(imageEmbedding)
    val logits = labels.prompts.map { p ->
        val dot = p.embedding.indices.sumOf { i -> p.embedding[i].toDouble() * image[i] }.toFloat()
        p.tag to labels.logitScale * dot + labels.logitBias
    }
    val best = logits.groupBy({ it.first }, { it.second }).mapValues { (_, v) -> v.max() }
    val top = best.values.maxOrNull() ?: return emptyList()
    val weights = best.mapValues { (_, logit) -> exp((logit - top).toDouble()) }
    val total = weights.values.sum()
    return best.keys.mapNotNull { name ->
        val tag = tagsBySerialName[name] ?: return@mapNotNull null
        val threshold = labels.thresholds[name] ?: return@mapNotNull null
        val share = (weights.getValue(name) / total).toFloat()
        TagScore(tag, share).takeIf { share >= threshold }
    }.sortedByDescending { it.probability }.take(MAX_TAGS_PER_PHOTO)
}
