package io.github.chamukalabs.ekigere.record

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WavTest {
    private fun temp(): File = File.createTempFile("wav", ".wav").apply { deleteOnExit() }

    private fun intAt(bytes: ByteArray, offset: Int) = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(offset)

    @Test fun headerDescribesVoiceFormat() {
        val h = Wav.header(Wav.VOICE, 3200)
        assertEquals(Wav.HEADER_BYTES, h.size)
        assertEquals("RIFF", String(h, 0, 4))
        assertEquals("WAVE", String(h, 8, 4))
        assertEquals(36 + 3200, intAt(h, 4))
        assertEquals(16_000, intAt(h, 24))
        assertEquals(32_000, intAt(h, 28))
        assertEquals(3200, intAt(h, 40))
    }

    @Test fun dataBytesRoundsDownToWholeSamples() {
        assertEquals(0, Wav.dataBytes(10))
        assertEquals(0, Wav.dataBytes(44))
        assertEquals(100, Wav.dataBytes(44 + 101))
    }

    @Test fun durationOfOneSecond() {
        assertEquals(1000, Wav.durationMs(32_000))
    }

    @Test fun writeSizesRewritesInPlace() {
        val file = temp()
        RandomAccessFile(file, "rw").use { raf ->
            raf.write(Wav.header(Wav.VOICE, 0))
            raf.write(ByteArray(640))
            Wav.writeSizes(raf, 640)
        }
        assertEquals(640L, Wav.declaredDataBytes(file))
        assertEquals(44L + 640, file.length())
    }

    @Test fun repairFixesHeaderOfKilledRecording() {
        val file = temp()
        val audio = ByteArray(1001) { it.toByte() }
        file.writeBytes(Wav.header(Wav.VOICE, 0) + audio)
        assertTrue(Wav.repair(file))
        assertEquals(1000L, Wav.declaredDataBytes(file))
        val kept = file.readBytes().copyOfRange(Wav.HEADER_BYTES, Wav.HEADER_BYTES + audio.size)
        assertArrayEquals(audio, kept)
        assertFalse(Wav.repair(file))
    }

    @Test fun repairTruncatedInsideHeader() {
        val file = temp()
        file.writeBytes(Wav.header(Wav.VOICE, 500).copyOf(20))
        assertTrue(Wav.repair(file))
        assertEquals(44L, file.length())
        assertEquals(0L, Wav.declaredDataBytes(file))
    }

    @Test fun repairIgnoresMissingFile() {
        assertFalse(Wav.repair(File("does-not-exist.wav")))
    }
}
