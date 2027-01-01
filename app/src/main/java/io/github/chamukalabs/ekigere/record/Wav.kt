package io.github.chamukalabs.ekigere.record

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Canonical 44 byte PCM WAV headers. Sizes can be rewritten in place while the file grows. */
object Wav {
    const val HEADER_BYTES = 44
    private const val RIFF_SIZE_OFFSET = 4L
    private const val DATA_SIZE_OFFSET = 40L
    private const val RIFF_SIZE_BEYOND_DATA = 36
    private const val FMT_CHUNK_BYTES = 16
    private const val FORMAT_PCM: Short = 1
    private const val BITS_PER_BYTE = 8

    data class Format(val sampleRate: Int, val channels: Int, val bitsPerSample: Int) {
        val blockAlign get() = channels * bitsPerSample / BITS_PER_BYTE
        val byteRate get() = sampleRate * blockAlign
    }

    val VOICE = Format(sampleRate = 16_000, channels = 1, bitsPerSample = 16)

    fun header(format: Format, dataBytes: Long): ByteArray {
        val size = dataBytes.coerceIn(0, Int.MAX_VALUE.toLong() - RIFF_SIZE_BEYOND_DATA).toInt()
        return ByteBuffer.allocate(HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(RIFF_SIZE_BEYOND_DATA + size)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(FMT_CHUNK_BYTES)
            putShort(FORMAT_PCM)
            putShort(format.channels.toShort())
            putInt(format.sampleRate)
            putInt(format.byteRate)
            putShort(format.blockAlign.toShort())
            putShort(format.bitsPerSample.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(size)
        }.array()
    }

    /** Audio bytes that a file of [fileLength] holds, rounded down to whole sample frames. */
    fun dataBytes(fileLength: Long, format: Format = VOICE): Long {
        val raw = (fileLength - HEADER_BYTES).coerceAtLeast(0)
        return raw - raw % format.blockAlign
    }

    fun durationMs(dataBytes: Long, format: Format = VOICE): Long = dataBytes * 1000 / format.byteRate

    fun writeSizes(file: RandomAccessFile, dataBytes: Long) {
        val size = dataBytes.coerceIn(0, Int.MAX_VALUE.toLong() - RIFF_SIZE_BEYOND_DATA).toInt()
        file.seek(RIFF_SIZE_OFFSET)
        file.write(littleEndian(RIFF_SIZE_BEYOND_DATA + size))
        file.seek(DATA_SIZE_OFFSET)
        file.write(littleEndian(size))
    }

    /** Sizes the header claims, or null when the file has no complete header. */
    fun declaredDataBytes(file: File): Long? {
        if (file.length() < HEADER_BYTES) return null
        val bytes = ByteArray(HEADER_BYTES)
        RandomAccessFile(file, "r").use { it.readFully(bytes) }
        if (String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF") return null
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(DATA_SIZE_OFFSET.toInt()).toLong() and 0xFFFFFFFFL
    }

    /**
     * Makes the header match the audio actually on disk. A file cut short inside the header gets a fresh header
     * with no audio, so nothing that was written is ever thrown away. Returns true when the file was changed.
     */
    fun repair(file: File, format: Format = VOICE): Boolean {
        if (!file.isFile) return false
        val length = file.length()
        val expected = dataBytes(length, format)
        if (length >= HEADER_BYTES && declaredDataBytes(file) == expected && hasFormat(file, format)) return false
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(0)
            raf.write(header(format, expected))
            raf.fd.sync()
        }
        return true
    }

    private fun hasFormat(file: File, format: Format): Boolean {
        val bytes = ByteArray(HEADER_BYTES)
        RandomAccessFile(file, "r").use { it.readFully(bytes) }
        val expected = header(format, 0)
        return (8 until DATA_SIZE_OFFSET.toInt()).all { bytes[it] == expected[it] }
    }

    private fun littleEndian(value: Int) = ByteBuffer.allocate(Int.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()
}
