package io.github.chamukalabs.ekigere.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.chamukalabs.ekigere.EkigereApp
import io.github.chamukalabs.ekigere.update.Build
import io.github.chamukalabs.ekigere.update.UpdateState
import io.github.chamukalabs.ekigere.update.megabytes

/** Looks for a newer version, downloads it and hands it to Android. Each step waits for its button. */
@Composable
fun UpdatesSection(app: EkigereApp) {
    val state by app.updates.state.collectAsStateWithLifecycle()
    var testBuilds by remember { mutableStateOf(app.settings.testBuilds) }
    val moving = state is UpdateState.Checking || state is UpdateState.Downloading || state is UpdateState.Installing
    Section("Updates")
    when (val s = state) {
        UpdateState.Idle -> Check(app, "Contacts GitHub when you press this, and sends nothing about you or your records.")
        UpdateState.Checking -> Text("Looking for a newer version.", style = Type.BODY)
        is UpdateState.Nothing -> Check(app, s.message)
        is UpdateState.Available -> Offer(app, s.build, "Download, ${megabytes(s.build.bytes)} MB")
        is UpdateState.Downloading -> Progress(app, s)
        is UpdateState.Ready -> Install(app, s.build)
        is UpdateState.Installing -> {
            Text("Answer the questions Android asks. Ekigere closes while it is updated, and your records stay.", style = Type.BODY)
            PlainButton("Ask me again", { app.updates.install(s.build) }, Modifier.fillMaxWidth())
        }
        is UpdateState.Failed -> {
            Text(s.message, style = Type.STRONG)
            s.build?.let { Offer(app, it, "Try again") } ?: Check(app, null)
        }
    }
    CheckRow("Also offer test builds", testBuilds, enabled = !moving, detail = "Newer, but not yet tried in the field") {
        app.settings.testBuilds = it
        testBuilds = it
        app.updates.forget()
    }
}

@Composable
private fun Check(app: EkigereApp, message: String?) {
    message?.let { Text(it, style = Type.BODY) }
    PlainButton("Check for updates", app.updates::check, Modifier.fillMaxWidth())
}

/** The permission comes before the download: giving it can make Android restart the app. */
@Composable
private fun Offer(app: EkigereApp, build: Build, button: String) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(app.updates.mayInstall) }
    LifecycleResumeEffect(Unit) {
        allowed = app.updates.mayInstall
        onPauseOrDispose { }
    }
    NewVersion(build)
    val wide = Modifier.fillMaxWidth()
    if (allowed) {
        MainButton(button, { app.updates.download(build) }, wide)
        return
    }
    Text("Android first wants to know that Ekigere may install its own updates.", style = Type.BODY)
    MainButton("Allow updates", { openInstallPermission(context) }, wide)
}

@Composable
private fun Progress(app: EkigereApp, state: UpdateState.Downloading) {
    NewVersion(state.build)
    LinearProgressIndicator({ state.bytes.toFloat() / state.build.bytes }, Modifier.fillMaxWidth(), color = LandColors.INK, trackColor = LandColors.LINE)
    Text("${megabytes(state.bytes)} of ${megabytes(state.build.bytes)} MB. You can go on working.", style = Type.DETAIL)
    PlainButton("Stop", app.updates::cancelDownload, Modifier.fillMaxWidth())
}

@Composable
private fun Install(app: EkigereApp, build: Build) {
    // Read so that this is drawn again when one of them starts or ends.
    app.store.state.collectAsStateWithLifecycle().value
    app.voice.recordingId.collectAsStateWithLifecycle().value
    app.exportJob.state.collectAsStateWithLifecycle().value
    val busy = app.busy()
    NewVersion(build)
    Text(busy ?: "Downloaded and checked. Ekigere closes while it is updated, and your records stay.", style = Type.BODY)
    MainButton("Install", { app.updates.install(build) }, Modifier.fillMaxWidth(), enabled = busy == null)
}

@Composable
private fun NewVersion(build: Build) = Text("Version ${build.version}${if (build.test) ", a test build" else ""}", style = Type.STRONG)

private fun openInstallPermission(context: Context) =
    context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", context.packageName, null)))
