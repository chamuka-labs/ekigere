package io.github.chamukalabs.ekigere.ui.capture

import android.view.Surface
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import io.github.chamukalabs.ekigere.EkigereApp
import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.HeadingQuality
import io.github.chamukalabs.ekigere.core.ObservationKind
import io.github.chamukalabs.ekigere.data.Store
import io.github.chamukalabs.ekigere.record.FRESH_FIX_MS
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

private const val MIN_FREE_BYTES = 40L * 1024 * 1024
private const val BEST_JPEG = 100
const val PHOTO_STORAGE_FULL = "Storage is full. Free some space to take photos."
const val PHOTO_NOT_SAVED = "The photo could not be saved. Storage may be full."
const val PHOTO_CAMERA_CLOSED = "The camera closed before the photo was saved."

/** Shared so that photos still in flight finish saving after the camera screen is gone. */
private val SAVER = Executors.newSingleThreadExecutor { Thread(it, "photo-saver") }

/**
 * Takes photos straight into the media folder. Each shot is written to a .part file and renamed, and only then
 * recorded, so an observation never points at a half written photo. Shots queue in CameraX and are never dropped.
 */
class PhotoTaker(private val app: EkigereApp) {
    val capture: ImageCapture = ImageCapture.Builder()
        .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
        .setJpegQuality(BEST_JPEG)
        .setResolutionSelector(
            ResolutionSelector.Builder().setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY).build(),
        )
        .build()

    private val _pending = MutableStateFlow(0)
    val pending: StateFlow<Int> = _pending
    private val _lastSaved = MutableStateFlow<String?>(null)

    /** Id of the newest saved photo observation. */
    val lastSaved: StateFlow<String?> = _lastSaved
    private val _failure = MutableStateFlow<String?>(null)
    val failure: StateFlow<String?> = _failure

    /**
     * Position is taken now, at the press. The direction is read again when the camera really takes the picture,
     * up to a second later: a device still turning would otherwise keep the direction it had before.
     */
    fun shoot(displayRotation: Int?, guide: SetGuide? = null) {
        if (app.store.mediaDir.usableSpace < MIN_FREE_BYTES) {
            _failure.value = PHOTO_STORAGE_FULL
            return
        }
        _failure.value = null
        val id = Store.newId()
        val fix = app.locator.fix.value?.takeIf { it.ageMs() <= FRESH_FIX_MS }
        val observed = Event.Observed(
            id = id,
            walkId = app.store.state.value.openWalk?.id,
            kind = ObservationKind.PHOTO,
            position = fix?.position(),
            headingDeg = app.compass.heading.value,
            file = "$id.jpg",
            headingQuality = app.compass.quality.value,
            photoSetId = guide?.setId,
        )
        val part = app.store.mediaFile("$id.jpg.part")
        val metadata = ImageCapture.Metadata().apply { location = fix?.location }
        val options = ImageCapture.OutputFileOptions.Builder(part).setMetadata(metadata).build()
        capture.targetRotation = displayRotation ?: Surface.ROTATION_0
        _pending.update { it + 1 }
        capture.takePicture(options, SAVER, Saved(observed, part, guide))
    }

    private inner class Saved(private var observed: Event.Observed, private val part: File, private val guide: SetGuide?) : ImageCapture.OnImageSavedCallback {
        override fun onCaptureStarted() {
            val quality = maxOf(app.compass.quality.value, observed.headingQuality ?: HeadingQuality.UNSURE)
            observed = observed.copy(headingDeg = app.compass.heading.value, headingQuality = quality)
        }

        override fun onImageSaved(output: ImageCapture.OutputFileResults) {
            val final = app.store.mediaFile(observed.file!!)
            if (!part.renameTo(final)) {
                done(PHOTO_NOT_SAVED)
                return
            }
            val view = guide?.viewOf(final)
            if (guide != null && view != null) observed = observed.copy(overlap = guide.shareWithLast(view))
            val stored = runCatching { app.store.record(observed) }.isSuccess
            if (stored && view != null) guide?.saved(view)
            if (stored) _lastSaved.value = observed.id
            done(if (stored) null else PHOTO_NOT_SAVED)
        }

        override fun onError(exception: ImageCaptureException) {
            val closed = exception.imageCaptureError == ImageCapture.ERROR_CAMERA_CLOSED
            done(if (closed) PHOTO_CAMERA_CLOSED else PHOTO_NOT_SAVED)
        }

        private fun done(failure: String?) {
            if (failure != null) _failure.value = failure
            _pending.update { it - 1 }
        }
    }
}
