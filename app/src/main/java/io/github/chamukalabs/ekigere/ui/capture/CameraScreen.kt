package io.github.chamukalabs.ekigere.ui.capture

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.chamukalabs.ekigere.EkigereApp
import io.github.chamukalabs.ekigere.core.HeadingQuality
import io.github.chamukalabs.ekigere.record.Compass
import io.github.chamukalabs.ekigere.record.FRESH_FIX_MS
import io.github.chamukalabs.ekigere.ui.CORNER
import io.github.chamukalabs.ekigere.ui.Icons
import io.github.chamukalabs.ekigere.ui.LandColors
import io.github.chamukalabs.ekigere.ui.MainButton
import io.github.chamukalabs.ekigere.ui.Space
import io.github.chamukalabs.ekigere.ui.Type
import kotlinx.coroutines.delay

private const val OVERLAY_ALPHA = 0.7f
private const val TICK_MS = 1_000L
private const val MS_PER_SECOND = 1_000L
private val EDGE = 24.dp
private val SHUTTER = 112.dp
const val CAMERA_IN_USE = "The camera is in use by another app. Close it and try again."
const val CAMERA_FAILED = "The camera could not open. Close this screen and try again."
const val CAMERA_DENIED = "Camera permission is off. Allow it in Settings."
const val NO_FIX_PHOTO = "No GPS fix. The photo will be saved without a position."

/** Full screen back camera. Shutters at both edges and on the volume keys; tags can be added right after a shot. */
@Composable
fun CameraScreen(app: EkigereApp, compass: Compass, onClose: () -> Unit, keys: CameraKeys? = null, photoSetId: String? = null) {
    val context = LocalContext.current
    if (context.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
        Notice(CAMERA_DENIED, onClose)
        return
    }
    val taker = remember { PhotoTaker(app) }
    val guide = remember(photoSetId) { photoSetId?.let { SetGuide(app, it) } }
    val previewView = remember { PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FIT_CENTER
            // The guide reads the picture several times a second. From the default surface that can block the screen.
            if (photoSetId != null) implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        } }
    val heading by compass.heading.collectAsStateWithLifecycle()
    var cameraError by remember { mutableStateOf<String?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val holder = Any()
        compass.acquire(holder)
        app.locator.acquire(holder)
        val provider = bindCamera(context, lifecycleOwner, previewView, taker) { cameraError = it }
        onDispose {
            provider.disposed = true
            provider.stopWatching?.invoke()
            provider.value?.unbindAll()
            compass.release(holder)
            app.locator.release(holder)
        }
    }
    val shoot by rememberUpdatedState { taker.shoot(previewView.display?.rotation, guide) }
    DisposableEffect(keys) {
        val fire = { shoot() }
        keys?.attach(fire)
        onDispose { keys?.detach(fire) }
    }

    guide?.let { SetGuideLoop(it, previewView) }
    // Empty input, so a tap beside the shutter never reaches the buttons under this screen.
    Box(Modifier.fillMaxSize().background(LandColors.INK).pointerInput(Unit) {}) {
        AndroidView({ previewView }, Modifier.fillMaxSize())
        Column(Modifier.align(Alignment.TopCenter).padding(EDGE), horizontalAlignment = Alignment.CenterHorizontally) {
            StatusPanel(app, compass, heading, cameraError ?: taker.failure.collectAsStateWithLifecycle().value)
        }
        CloseButton(taker, onClose, Modifier.align(Alignment.TopStart).padding(EDGE))
        Shutter({ shoot() }, Modifier.align(Alignment.CenterStart).padding(EDGE))
        Shutter({ shoot() }, Modifier.align(Alignment.CenterEnd).padding(EDGE))
        val bottom = Modifier.align(Alignment.BottomCenter).padding(EDGE)
        if (guide == null) AfterShot(app, taker, bottom) else SetGuidePanel(app, guide, bottom)
    }
}

/** Holds the provider once it is ready, so dispose can unbind it. */
private class ProviderHolder {
    var value: ProcessCameraProvider? = null
    var disposed = false
    var stopWatching: (() -> Unit)? = null
}

private fun bindCamera(
    context: Context,
    owner: LifecycleOwner,
    previewView: PreviewView,
    taker: PhotoTaker,
    onError: (String?) -> Unit,
): ProviderHolder {
    val holder = ProviderHolder()
    val future = ProcessCameraProvider.getInstance(context)
    future.addListener({
        if (holder.disposed) return@addListener
        val provider = runCatching { future.get() }.getOrNull() ?: return@addListener onError(CAMERA_FAILED)
        holder.value = provider
        val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
        val camera = runCatching {
            provider.unbindAll()
            provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, taker.capture)
        }.getOrElse { return@addListener onError(CAMERA_FAILED) }
        val watcher = Observer<CameraState> { state -> onError(cameraMessage(state)) }
        camera.cameraInfo.cameraState.observe(owner, watcher)
        holder.stopWatching = { camera.cameraInfo.cameraState.removeObserver(watcher) }
    }, ContextCompat.getMainExecutor(context))
    return holder
}

private fun cameraMessage(state: CameraState): String? {
    val error = state.error ?: return null
    return when (error.code) {
        CameraState.ERROR_CAMERA_IN_USE, CameraState.ERROR_MAX_CAMERAS_IN_USE -> CAMERA_IN_USE
        else -> if (error.type == CameraState.ErrorType.CRITICAL) CAMERA_FAILED else null
    }
}

@Composable
private fun StatusPanel(app: EkigereApp, compass: Compass, heading: Float?, failure: String?) {
    val fix by app.locator.fix.collectAsStateWithLifecycle()
    val quality by compass.quality.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.nanoTime()
            delay(TICK_MS)
        }
    }
    val current = remember(now, fix) { fix?.takeIf { it.ageMs() <= FRESH_FIX_MS } }
    val position = current?.let { "GPS within %.0f m, %d s old".format(it.location.accuracy, it.ageMs() / MS_PER_SECOND) }
    val warnings = buildList {
        failure?.let { add(it) }
        if (position == null) add(NO_FIX_PHOTO)
        when (quality) {
            HeadingQuality.STEADY -> Unit
            HeadingQuality.TURNING -> add("Hold still, the direction is settling.")
            HeadingQuality.UNSURE -> add("Compass unsure. Move the device in a figure of eight.")
        }
    }
    Column(
        Modifier.background(LandColors.INK.copy(alpha = OVERLAY_ALPHA), CORNER).padding(horizontal = Space.L, vertical = Space.M),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        warnings.forEach { Text(it, style = Type.STRONG.copy(color = LandColors.PAPER)) }
        Text(listOfNotNull(position, headingText(heading)).joinToString(". "), style = Type.BODY.copy(color = LandColors.PAPER))
    }
}

@Composable
private fun Shutter(onShoot: () -> Unit, modifier: Modifier) {
    Box(
        modifier
            .size(SHUTTER)
            .clip(CircleShape)
            .background(LandColors.PAPER)
            .border(8.dp, LandColors.MUTED, CircleShape)
            .semantics { contentDescription = "Take photo" }
            .clickable(onClick = onShoot),
    )
}

/** Waits for photos still being saved, because closing the camera would cancel them. */
@Composable
private fun CloseButton(taker: PhotoTaker, onClose: () -> Unit, modifier: Modifier) {
    val pending by taker.pending.collectAsStateWithLifecycle()
    var closing by remember { mutableStateOf(false) }
    LaunchedEffect(closing, pending) { if (closing && pending == 0) onClose() }
    val label = if (closing && pending > 0) "Saving $pending photos" else "Close"
    BackHandler { closing = true }
    MainButton(label, { closing = true }, modifier, Icons.CLOSE)
}

@Composable
private fun Notice(text: String, onClose: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(48.dp), verticalArrangement = Arrangement.spacedBy(Space.L, Alignment.CenterVertically)) {
        Text(text, style = Type.TITLE)
        MainButton("Close", onClose)
    }
}
