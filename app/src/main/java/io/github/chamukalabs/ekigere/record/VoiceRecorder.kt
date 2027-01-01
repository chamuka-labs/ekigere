package io.github.chamukalabs.ekigere.record

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.PowerManager
import io.github.chamukalabs.ekigere.EkigereApp
import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.ObservationKind
import io.github.chamukalabs.ekigere.data.Store
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.math.abs
import kotlin.math.max

private const val CHUNK_MS = 100
private const val FLUSH_EVERY_MS = 1_000L
private const val MIN_FREE_BYTES = 20L * 1024 * 1024
private const val FULL_SCALE = 32768f
private const val WAKE_LOCK_TAG = "ekigere:voice"

const val MIC_DENIED = "Microphone permission is off. Allow it in Settings."
const val MIC_BUSY = "The microphone is in use by another app."
const val STORAGE_FULL = "Storage is full. The voice note was kept up to here."
const val STORAGE_FULL_BEFORE = "Storage is full. Free some space to record."
const val MIC_STOPPED = "The microphone stopped. The voice note was kept up to here."

/**
 * Voice notes as 16 kHz mono WAV, written straight to the media folder. The observation is stored the moment
 * the microphone is live, and the file is synced every second, so a killed app keeps everything but the last second.
 */
class VoiceRecorder(private val app: EkigereApp, private val heading: () -> Float? = { null }) {
    private val format = Wav.VOICE
    private val chunkBytes = format.byteRate * CHUNK_MS / 1000

    private val _recordingId = MutableStateFlow<String?>(null)
    val recordingId: StateFlow<String?> = _recordingId
    private val _level = MutableStateFlow(0f)

    /** Peak loudness of the last tenth of a second, 0 to 1. */
    val level: StateFlow<Float> = _level
    private val _elapsedMs = MutableStateFlow(0L)
    val elapsedMs: StateFlow<Long> = _elapsedMs
    private val _failure = MutableStateFlow<String?>(null)
    val failure: StateFlow<String?> = _failure

    @Volatile private var running = false
    private var worker: Thread? = null

    val isRecording get() = _recordingId.value != null

    /** Starts a new note. Returns false and sets [failure] when it could not start. */
    @Synchronized
    fun start(): Boolean {
        if (isRecording) return true
        _failure.value = null
        val problem = precheck()
        if (problem != null) return fail(problem)
        val record = openMic() ?: return fail(MIC_BUSY)
        val id = Store.newId()
        val file = app.store.mediaFile("$id.wav")
        val raf = try {
            createWav(file)
        } catch (e: IOException) {
            record.release()
            return fail(STORAGE_FULL_BEFORE)
        }
        val observed = Event.Observed(
            id = id,
            walkId = app.store.state.value.openWalk?.id,
            kind = ObservationKind.VOICE,
            position = app.locator.freshPosition(),
            headingDeg = heading(),
            file = file.name,
        )
        try {
            app.store.record(observed)
        } catch (e: RuntimeException) {
            record.release()
            raf.close()
            return fail(STORAGE_FULL_BEFORE)
        }
        _elapsedMs.value = 0
        _recordingId.value = id
        running = true
        worker = Thread({ capture(record, raf) }, "voice-recorder").apply { start() }
        return true
    }

    fun stop() {
        running = false
        worker?.join()
        worker = null
    }

    /** Fixes headers left wrong by a killed process. Run once at app start, off the main thread. */
    fun repairAll(): Int {
        val current = _recordingId.value?.let { "$it.wav" }
        val files = app.store.mediaDir.listFiles { f -> f.name.endsWith(".wav") && f.name != current }.orEmpty()
        return files.count { runCatching { Wav.repair(it, format) }.getOrDefault(false) }
    }

    private fun precheck(): String? = when {
        app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED -> MIC_DENIED
        app.store.mediaDir.usableSpace < MIN_FREE_BYTES -> STORAGE_FULL_BEFORE
        else -> null
    }

    private fun fail(message: String): Boolean {
        _failure.value = message
        return false
    }

    @SuppressLint("MissingPermission")
    private fun openMic(): AudioRecord? {
        val minBuffer = AudioRecord.getMinBufferSize(format.sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuffer <= 0) return null
        val record = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.MIC, format.sampleRate, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, max(minBuffer, chunkBytes * 4),
            )
        }.getOrNull() ?: return null
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return null
        }
        runCatching { record.startRecording() }
        if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            record.release()
            return null
        }
        return record
    }

    private fun createWav(file: File): RandomAccessFile {
        val raf = RandomAccessFile(file, "rw")
        try {
            raf.write(Wav.header(format, 0))
            raf.fd.sync()
        } catch (e: IOException) {
            raf.close()
            throw e
        }
        return raf
    }

    private fun capture(record: AudioRecord, raf: RandomAccessFile) {
        val wakeLock = app.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)
            .apply { acquire() }
        var dataBytes = 0L
        try {
            dataBytes = pump(record, raf)
        } finally {
            record.runCatching { stop() }
            record.release()
            runCatching { Wav.writeSizes(raf, dataBytes); raf.fd.sync() }
            runCatching { raf.close() }
            wakeLock.release()
            _level.value = 0f
            _recordingId.value = null
        }
    }

    /** Copies microphone audio to the file until stopped or failed. Returns the audio bytes written. */
    private fun pump(record: AudioRecord, raf: RandomAccessFile): Long {
        val buffer = ByteArray(chunkBytes)
        var dataBytes = 0L
        var flushedAt = System.nanoTime()
        while (running) {
            val read = record.read(buffer, 0, buffer.size)
            if (read < 0) {
                _failure.value = MIC_STOPPED
                break
            }
            try {
                raf.write(buffer, 0, read)
                dataBytes += read
                if (elapsedSince(flushedAt) >= FLUSH_EVERY_MS) {
                    flush(raf, dataBytes)
                    flushedAt = System.nanoTime()
                }
            } catch (e: IOException) {
                _failure.value = STORAGE_FULL
                break
            }
            _level.value = peak(buffer, read)
            _elapsedMs.value = Wav.durationMs(dataBytes, format)
        }
        return dataBytes
    }

    private fun flush(raf: RandomAccessFile, dataBytes: Long) {
        Wav.writeSizes(raf, dataBytes)
        raf.seek(Wav.HEADER_BYTES + dataBytes)
        raf.fd.sync()
    }

    private fun elapsedSince(nanos: Long) = (System.nanoTime() - nanos) / 1_000_000

    private fun peak(buffer: ByteArray, length: Int): Float {
        var loudest = 0
        for (i in 0 until length - 1 step 2) {
            val sample = (buffer[i].toInt() and 0xFF) or (buffer[i + 1].toInt() shl 8)
            loudest = max(loudest, abs(sample.toShort().toInt()))
        }
        return (loudest / FULL_SCALE).coerceIn(0f, 1f)
    }
}
