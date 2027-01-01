package io.github.chamukalabs.ekigere.reads

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer

const val MODEL_THREADS = 4
const val WHISPER_MODEL = "whisper base.en int8, sherpa-onnx 2.0.4"
private const val SIGLIP_FILE = "vision_model_int8.onnx"
private const val LABELS_FILE = "labels.json"
/** Some processors run the int8 model wrongly and still return numbers. Below this it does not agree with the laptop. */
private const val MIN_CHECK_COSINE = 0.98f
private const val TENSOR_BATCH = 1L
private const val TENSOR_CHANNELS = 3L

/** Keeps the decoded photo at least this many pixels on its short side, so the 224 resize still averages detail. */
private const val MIN_DECODE_SIDE = 896

fun siglipFiles(dir: File?) = dir?.let { listOf(File(it, SIGLIP_FILE), File(it, LABELS_FILE)) }
fun whisperFiles(dir: File?) = dir?.let { d -> listOf("encoder.int8.onnx", "decoder.int8.onnx", "tokens.txt").map { File(d, it) } }

/** Decodes a photo smaller than full size and turns it upright, as the camera meant it to be seen. */
fun decodeUpright(file: File, minSide: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= minSide) sample *= 2
    val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    val degrees = ExifInterface(file.path).rotationDegrees
    if (degrees == 0) return bitmap
    val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees.toFloat()) }, true)
    if (rotated !== bitmap) bitmap.recycle()
    return rotated
}

class PhotoModel(dir: File) : Closeable {
    val labels = Labels.parse(File(dir, LABELS_FILE).readText())
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = env.createSession(
        File(dir, SIGLIP_FILE).path,
        OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(MODEL_THREADS)
            setInterOpNumThreads(1)
        },
    )

    fun tags(file: File): List<TagScore> {
        val bitmap = decodeUpright(file, MIN_DECODE_SIDE) ?: throw IllegalStateException("The photo could not be opened.")
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val image = RgbImage.fromArgb(bitmap.width, bitmap.height, pixels)
        bitmap.recycle()
        return scoreTags(labels, embed(image))
    }

    /** True when this device gets the laptop's answer for a known image. */
    fun worksHere(): Boolean {
        val expected = labels.checkEmbedding.toFloatArray()
        if (expected.isEmpty()) return false
        val agreement = cosine(expected, embed(checkImage()))
        Log.i("Ekigere", "photo model agreement $agreement")
        return agreement >= MIN_CHECK_COSINE
    }

    private fun embed(image: RgbImage): FloatArray {
        val size = labels.imageSize.toLong()
        val shape = longArrayOf(TENSOR_BATCH, TENSOR_CHANNELS, size, size)
        OnnxTensor.createTensor(env, FloatBuffer.wrap(siglipPixels(image)), shape).use { input ->
            session.run(mapOf(labels.input to input)).use { result ->
                @Suppress("UNCHECKED_CAST")
                return (result.get(labels.output).get().value as Array<FloatArray>)[0]
            }
        }
    }

    override fun close() = session.close()
}

class SpeechModel(dir: File) : Closeable {
    private val recognizer = OfflineRecognizer(
        null,
        OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SPEECH_RATE, featureDim = 80),
            modelConfig = OfflineModelConfig(
                whisper = OfflineWhisperModelConfig(
                    encoder = File(dir, "encoder.int8.onnx").path,
                    decoder = File(dir, "decoder.int8.onnx").path,
                    language = "en",
                    task = "transcribe",
                ),
                tokens = File(dir, "tokens.txt").path,
                numThreads = MODEL_THREADS,
                modelType = "whisper",
            ),
        ),
    )

    /** One chunk of at most 30 s. */
    fun transcribe(samples: FloatArray): String {
        val stream = recognizer.createStream()
        try {
            stream.acceptWaveform(samples, SPEECH_RATE)
            recognizer.decode(stream)
            return recognizer.getResult(stream).text.trim()
        } finally {
            stream.release()
        }
    }

    override fun close() = recognizer.release()
}
