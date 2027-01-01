package io.github.chamukalabs.ekigere.reads

import android.os.Process
import io.github.chamukalabs.ekigere.EkigereApp
import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.LandState
import io.github.chamukalabs.ekigere.core.Observation
import io.github.chamukalabs.ekigere.core.ObservationKind
import io.github.chamukalabs.ekigere.core.SuggestionSource
import io.github.chamukalabs.ekigere.core.findFlags
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.Executors
import kotlin.coroutines.coroutineContext

const val PHOTO_MODEL_MISSING = "The photo model is not on this tablet yet."
const val PHOTO_MODEL_WRONG = "Photo tags are off: this device does not run the photo model correctly."
const val SPEECH_MODEL_MISSING = "The speech model is not on this tablet yet."
const val WALK_OPEN = "Reading is off during a walk. End the walk first."

data class ItemRead(val observationId: String, val kind: ObservationKind, val ms: Long, val outcome: String)

data class ReadProgress(
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val items: List<ItemRead> = emptyList(),
    val messages: List<String> = emptyList(),
)

/** Photos and notes that no model has read yet. [unread] skips what was read this session without a result. */
fun unreadPhotos(state: LandState, seen: Set<String>) = unread(state, ObservationKind.PHOTO, SuggestionSource.PHOTO_TAG, seen)
fun unreadNotes(state: LandState, seen: Set<String>) = unread(state, ObservationKind.VOICE, SuggestionSource.TRANSCRIPT, seen)

private fun unread(state: LandState, kind: ObservationKind, source: SuggestionSource, seen: Set<String>): List<Observation> {
    val read = state.suggestions.values.filter { it.source == source }.flatMap { it.evidence }.toSet()
    return state.observations.values
        .filter { it.kind == kind && it.file != null && it.id !in read && it.id !in seen }
        .sortedBy { it.atMs }
}

/**
 * Runs the photo and speech models only when asked, never during a walk, one model in memory at a time,
 * on one low-priority thread.
 */
class Reader(private val app: EkigereApp) {
    private val dispatcher = Executors.newSingleThreadExecutor { task ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            task.run()
        }, "ekigere-reader")
    }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private var job: Job? = null

    /** Read without a result this session; a photo with no clear tag is not read again until the app restarts. */
    private val seen = mutableSetOf<String>()

    private val _progress = MutableStateFlow(ReadProgress())
    val progress: StateFlow<ReadProgress> = _progress

    fun start() {
        if (job?.isActive == true) return
        if (app.store.state.value.openWalk != null) {
            _progress.value = ReadProgress(messages = listOf(WALK_OPEN))
            return
        }
        val state = app.store.state.value
        val photos = unreadPhotos(state, seen)
        val notes = unreadNotes(state, seen)
        _progress.value = ReadProgress(running = true, total = photos.size + notes.size)
        job = scope.launch {
            try {
                readPhotos(photos)
                readNotes(notes)
                raiseFlags()
            } catch (e: CancellationException) {
                say("Reading was stopped.")
                throw e
            } catch (e: Throwable) {
                // A model that cannot load (a bad file, a missing native library) must not take the app down.
                say("Reading failed: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                _progress.update { it.copy(running = false) }
            }
        }
    }

    fun cancel() { job?.cancel() }

    /** Stops the thread for good; call when the owner of this reader goes away. */
    fun close() {
        scope.coroutineContext[Job]?.cancel()
        dispatcher.close()
    }

    private fun say(message: String) = _progress.update { it.copy(messages = it.messages + message) }

    private suspend fun readPhotos(photos: List<Observation>) {
        if (photos.isEmpty()) return
        val dir = app.modelsDir?.let { File(it, "siglip2") }
        if (siglipFiles(dir)?.all(File::isFile) != true) {
            say(PHOTO_MODEL_MISSING)
            _progress.update { it.copy(total = it.total - photos.size) }
            return
        }
        PhotoModel(dir!!).use { model ->
            if (!model.worksHere()) {
                say(PHOTO_MODEL_WRONG)
                _progress.update { it.copy(total = it.total - photos.size) }
                return
            }
            photos.forEach { photo -> readOne(photo) { file -> tagPhoto(model, photo, file) } }
        }
    }

    private suspend fun readNotes(notes: List<Observation>) {
        if (notes.isEmpty()) return
        val dir = app.modelsDir?.let { File(it, "whisper") }
        if (whisperFiles(dir)?.all(File::isFile) != true) {
            say(SPEECH_MODEL_MISSING)
            _progress.update { it.copy(total = it.total - notes.size) }
            return
        }
        SpeechModel(dir!!).use { model ->
            notes.forEach { note -> readOne(note) { file -> transcribe(model, note, file) } }
        }
    }

    /** One bad file is reported and skipped; the rest are still read. */
    private suspend fun readOne(obs: Observation, read: suspend (File) -> String) {
        coroutineContext.ensureActive()
        if (app.store.state.value.openWalk != null) {
            say(WALK_OPEN)
            throw CancellationException(WALK_OPEN)
        }
        val started = System.nanoTime()
        val outcome = try {
            val file = app.store.mediaFile(obs.file!!)
            if (file.isFile) read(file) else "The file is missing."
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            "Could not read this file: ${e.message ?: e.javaClass.simpleName}"
        } catch (e: OutOfMemoryError) {
            "Not enough memory to read this file."
        }
        val ms = (System.nanoTime() - started) / NANOS_PER_MS
        _progress.update { it.copy(done = it.done + 1, items = it.items + ItemRead(obs.id, obs.kind, ms, outcome)) }
    }

    private fun tagPhoto(model: PhotoModel, photo: Observation, file: File): String {
        val tags = model.tags(file)
        if (tags.isEmpty()) {
            seen += photo.id
            return "No tag was clear enough."
        }
        tags.forEach { score ->
            app.store.record(
                Event.Suggested(
                    id = "tag:${photo.id}:${score.tag.name.lowercase()}",
                    source = SuggestionSource.PHOTO_TAG,
                    text = "This photo may show ${score.tag.label.lowercase()}.",
                    tag = score.tag,
                    confidence = score.probability,
                    evidence = listOf(photo.id),
                    model = model.labels.modelName,
                    at = photo.position?.point,
                ),
            )
        }
        return tags.joinToString { it.tag.label }
    }

    private suspend fun transcribe(model: SpeechModel, note: Observation, file: File): String {
        val samples = wavSamples(file.readBytes())
        val parts = splitAtQuiet(samples).map { range ->
            coroutineContext.ensureActive()
            model.transcribe(samples.copyOfRange(range.first, range.last + 1))
        }
        val text = parts.filter { it.isNotBlank() }.joinToString(" ")
        if (text.isBlank()) {
            seen += note.id
            return "No words were heard."
        }
        app.store.record(
            Event.Suggested(
                id = "transcript:${note.id}",
                source = SuggestionSource.TRANSCRIPT,
                text = text,
                evidence = listOf(note.id),
                model = WHISPER_MODEL,
                at = note.position?.point,
            ),
        )
        return "${parts.size} part${if (parts.size == 1) "" else "s"} read"
    }

    private fun raiseFlags() {
        val flags = findFlags(app.store.state.value)
        flags.forEach { app.store.record(it) }
        if (flags.isNotEmpty()) say("${flags.size} new place${if (flags.size == 1) "" else "s"} to check.")
    }

    private companion object {
        const val NANOS_PER_MS = 1_000_000L
    }
}
