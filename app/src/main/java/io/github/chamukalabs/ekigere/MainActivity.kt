package io.github.chamukalabs.ekigere

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.chamukalabs.ekigere.record.RecordingService
import io.github.chamukalabs.ekigere.ui.HomeScreen
import io.github.chamukalabs.ekigere.ui.LandTheme
import io.github.chamukalabs.ekigere.ui.MainButton
import io.github.chamukalabs.ekigere.ui.PlainButton
import io.github.chamukalabs.ekigere.ui.Space
import io.github.chamukalabs.ekigere.ui.Type
import io.github.chamukalabs.ekigere.ui.capture.CameraKeys
import io.github.chamukalabs.ekigere.ui.openAppSettings

private val PERMISSIONS = arrayOf(
    Manifest.permission.ACCESS_FINE_LOCATION,
    Manifest.permission.ACCESS_COARSE_LOCATION,
    Manifest.permission.CAMERA,
    Manifest.permission.RECORD_AUDIO,
)

private val TEXT_WIDTH = 560.dp

class MainActivity : ComponentActivity() {
    private val app get() = application as EkigereApp
    private val cameraKeys = CameraKeys()
    private var granted by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            LandTheme {
                if (granted) HomeScreen(app, cameraKeys) else PermissionScreen { granted = hasLocation(); onReady() }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        granted = hasLocation()
        onReady()
    }

    override fun onStop() {
        // Without a walk there is no recorder service, and Android feeds a hidden app silence.
        if (app.store.state.value.openWalk == null) app.voice.stop()
        if (granted) app.locator.release(this)
        super.onStop()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent) = cameraKeys.onKeyDown(keyCode, event) || super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: KeyEvent) = cameraKeys.onKeyUp(keyCode) || super.onKeyUp(keyCode, event)

    private fun onReady() {
        if (!granted) return
        app.locator.acquire(this)
        if (app.store.state.value.openWalk != null) RecordingService.resume(this)
    }

    private fun hasLocation() =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
}

@Composable
private fun PermissionScreen(onAnswer: () -> Unit) {
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { onAnswer() }
    Column(
        Modifier.fillMaxSize().padding(48.dp),
        verticalArrangement = Arrangement.spacedBy(Space.L, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = TEXT_WIDTH), verticalArrangement = Arrangement.spacedBy(Space.L)) {
            Text("Ekigere", style = Type.TITLE)
            Text("Walk a place and keep what you find: the track, photos, voice notes and outlines. Everything stays on this device.", style = Type.BODY)
            Text("It needs your location to record a walk, and the camera and microphone for photos and notes. Choose precise location. Then set location to \"Allow all the time\", so a walk goes on if Android restarts the app.", style = Type.BODY)
            MainButton("Allow", { ask.launch(PERMISSIONS) }, Modifier.fillMaxWidth())
            PlainButton("Open settings", { openAppSettings(context) }, Modifier.fillMaxWidth())
        }
    }
}
