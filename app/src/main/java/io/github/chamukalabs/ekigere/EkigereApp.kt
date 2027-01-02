package io.github.chamukalabs.ekigere

import android.app.Application
import android.util.Log
import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.ObservationKind
import io.github.chamukalabs.ekigere.core.TrackPoint
import io.github.chamukalabs.ekigere.data.Settings
import io.github.chamukalabs.ekigere.data.Store
import io.github.chamukalabs.ekigere.record.Compass
import io.github.chamukalabs.ekigere.record.Locator
import io.github.chamukalabs.ekigere.record.VoiceRecorder
import io.github.chamukalabs.ekigere.ui.ExportJob
import io.github.chamukalabs.ekigere.ui.ExportState
import io.github.chamukalabs.ekigere.ui.RestoreJob
import io.github.chamukalabs.ekigere.ui.RestoreState
import io.github.chamukalabs.ekigere.update.Updates
import java.io.File
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class EkigereApp : Application() {
    val settings by lazy { Settings(this) }
    val store by lazy { Store(this) }
    val locator by lazy { Locator(this) }
    val compass by lazy { Compass(this) }
    val voice by lazy { VoiceRecorder(this) { compass.heading.value } }

    val exportJob by lazy { ExportJob(this) }
    val restoreJob by lazy { RestoreJob(this) }
    val updates by lazy { Updates(this) }

    /** Why the app must not be closed now, or null. */
    fun busy(): String? = when {
        store.state.value.openWalk != null -> "End the walk first. Installing closes the app."
        voice.isRecording -> "Stop the voice note first. Installing closes the app."
        exportJob.state.value is ExportState.Running -> "Wait for the export to finish. Installing closes the app."
        restoreJob.state.value is RestoreState.Running -> "Wait for the restore to finish. Installing closes the app."
        else -> null
    }

    /** Filled over USB from the laptop; see tools/landpack. Null while external storage is not mounted. */
    val landPackDir: File? get() = getExternalFilesDir("landpack")
    val modelsDir: File? get() = getExternalFilesDir("models")

    private val _liveTrack = MutableStateFlow<List<TrackPoint>>(emptyList())

    /** The track of the walk in progress, including what was recorded before a restart. */
    val liveTrack: StateFlow<List<TrackPoint>> = _liveTrack

    private val _storageFailure = MutableStateFlow<String?>(null)

    /** Set when a point could not be written, usually a full disk. The walk screen must show it. */
    val storageFailure: StateFlow<String?> = _storageFailure

    fun onStorageFailure(e: Exception) {
        Log.e("Ekigere", "Track point not stored", e)
        _storageFailure.value = "The walk is NOT being saved. Free some space on the tablet."
    }

    override fun onCreate() {
        super.onCreate()
        // Before anything shows or writes a time.
        settings
        store.state.value.openWalk?.let { _liveTrack.value = store.track(it.id) }
        val startedAt = System.currentTimeMillis()
        thread(name = "media-repair") {
            // First: half a restore must not be taken for photos that lost their record.
            store.restorer.finishInterrupted()
            voice.repairAll()
            adoptLostPhotos(startedAt)
            updates.tidy()
        }
    }

    /** A kill between saving a photo and recording it leaves a file nothing points to. The photo keeps its place in EXIF. */
    private fun adoptLostPhotos(startedAt: Long) {
        val known = store.events().mapNotNull { (it.event as? Event.Observed)?.file }.toSet()
        val lost = store.mediaDir.listFiles { f -> f.extension == "jpg" && f.lastModified() < startedAt && f.name !in known }.orEmpty()
        for (file in lost) {
            val photo = Event.Observed(file.nameWithoutExtension, null, ObservationKind.PHOTO, null, file = file.name, name = "Recovered photo")
            store.record(photo, file.lastModified())
        }
    }

    fun onTrackPoint(point: TrackPoint) {
        _storageFailure.value = null
        val sameWalk = _liveTrack.value.firstOrNull()?.walkId == point.walkId
        _liveTrack.value = if (sameWalk) _liveTrack.value + point else listOf(point)
    }
}
