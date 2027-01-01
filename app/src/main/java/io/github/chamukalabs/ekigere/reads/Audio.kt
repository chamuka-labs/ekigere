package io.github.chamukalabs.ekigere.reads

import java.nio.ByteBuffer
import java.nio.ByteOrder

const val SPEECH_RATE = 16_000

/** Whisper reads 30 s at a time; a little under leaves room for the cut to move to a quiet point. */
const val MAX_CHUNK_S = 28
const val QUIET_SEARCH_S = 8
const val QUIET_WINDOW_MS = 100
private const val MS_PER_S = 1000
private const val PCM16_SCALE = 32768f
private const val RIFF_HEADER = 12
private const val CHUNK_HEADER = 8
private const val PCM = 1
private const val BITS = 16

class AudioFormatException(message: String) : Exception(message)

/**
 * Mono 16-bit PCM from a WAV file, as floats in -1..1. A data size the recorder could not finish writing
 * is taken from the file length instead, so an interrupted note is still read.
 */
fun wavSamples(bytes: ByteArray): FloatArray {
    val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    if (bytes.size < RIFF_HEADER || String(bytes, 0, 4) != "RIFF" || String(bytes, 8, 4) != "WAVE") {
        throw AudioFormatException("This note is not a WAV file.")
    }
    var at = RIFF_HEADER
    var formatOk = false
    while (at + CHUNK_HEADER <= bytes.size) {
        val id = String(bytes, at, 4)
        val size = buffer.getInt(at + 4)
        val body = at + CHUNK_HEADER
        if (id == "fmt ") formatOk = checkFormat(buffer, body)
        if (id == "data") {
            if (!formatOk) throw AudioFormatException("This note is not 16 kHz mono sound.")
            val end = if (size <= 0 || body + size > bytes.size) bytes.size else body + size
            return pcm16(buffer, body, end)
        }
        if (size < 0 || body + size > bytes.size) break
        at = body + size + (size and 1)
    }
    throw AudioFormatException("This note has no sound in it.")
}

private fun checkFormat(buffer: ByteBuffer, body: Int): Boolean =
    buffer.getShort(body).toInt() == PCM && buffer.getShort(body + 2).toInt() == 1 &&
        buffer.getInt(body + 4) == SPEECH_RATE && buffer.getShort(body + 14).toInt() == BITS

private fun pcm16(buffer: ByteBuffer, start: Int, end: Int): FloatArray {
    val count = (end - start) / 2
    return FloatArray(count) { buffer.getShort(start + it * 2) / PCM16_SCALE }
}

/** Ranges of at most [MAX_CHUNK_S], each cut in the quietest short window near its end. */
fun splitAtQuiet(samples: FloatArray, rate: Int = SPEECH_RATE): List<IntRange> {
    val maxLength = MAX_CHUNK_S * rate
    val window = rate * QUIET_WINDOW_MS / MS_PER_S
    val ranges = mutableListOf<IntRange>()
    var start = 0
    while (samples.size - start > maxLength) {
        val searchFrom = start + maxLength - QUIET_SEARCH_S * rate
        val cut = quietest(samples, searchFrom, start + maxLength, window)
        ranges += start until cut
        start = cut
    }
    if (start < samples.size) ranges += start until samples.size
    return ranges
}

/** The middle of the lowest-energy window, so a word is never cut in half when a pause exists. */
private fun quietest(samples: FloatArray, from: Int, to: Int, window: Int): Int {
    var bestAt = to
    var bestEnergy = Double.MAX_VALUE
    var w = from
    while (w + window <= to) {
        var energy = 0.0
        for (i in w until w + window) energy += samples[i].toDouble() * samples[i]
        if (energy < bestEnergy) {
            bestEnergy = energy
            bestAt = w + window / 2
        }
        w += window / 2
    }
    return bestAt
}
