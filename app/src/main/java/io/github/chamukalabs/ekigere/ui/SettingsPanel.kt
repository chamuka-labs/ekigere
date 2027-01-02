package io.github.chamukalabs.ekigere.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.fillMaxWidth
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
import io.github.chamukalabs.ekigere.core.Zone

/** What the device must allow for a long walk, the time zone, updates, and which version this is. */
@Composable
fun SettingsPanel(app: EkigereApp, onClose: () -> Unit) {
    val context = LocalContext.current
    val state by app.store.state.collectAsStateWithLifecycle()
    val exporting = app.exportJob.state.collectAsStateWithLifecycle().value is ExportState.Running
    var alwaysLocation by remember { mutableStateOf(mayLocateAlways(context)) }
    var unrestricted by remember { mutableStateOf(mayRunLong(context)) }
    // The answers are given in the system settings, so they are read again on the way back.
    LifecycleResumeEffect(Unit) {
        alwaysLocation = mayLocateAlways(context)
        unrestricted = mayRunLong(context)
        onPauseOrDispose { }
    }
    Sheet("Settings", onClose) {
        Section("Long walks")
        ListRow("Location all the time", if (alwaysLocation) "Allowed" else "Not allowed. A walk may stop if Android restarts the app.", { openAppSettings(context) })
        ListRow("Battery", if (unrestricted) "Not limited" else "Limited. Android may stop a walk with the screen off.", { askUnrestricted(context) })
        Text("Some makers also stop apps by themselves. On a Huawei device search the settings for Launch manager or App launch, set Ekigere to manual and turn on all three switches. The app cannot check this.", style = Type.DETAIL)
        Section("Time zone")
        // A change half way would give one export two zones.
        if (exporting) Text("Times are shown for ${Zone.id}. It can be changed when the export is done.", style = Type.BODY) else ZoneChoice(app)
        UpdatesSection(app)
        Section("About")
        Text("Ekigere ${version(context)}", style = Type.BODY)
        Text("${count(state.walks.size, "walk")} and ${count(state.observations.size, "record")} on this device. They leave it only through an export.", style = Type.DETAIL)
    }
}

/** A device often has the wrong zone, and then every time in the export is hours off. */
@Composable
private fun ZoneChoice(app: EkigereApp) {
    var editing by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf(Zone.id) }
    var unknown by remember { mutableStateOf(false) }
    if (!editing) {
        ListRow(Zone.id, "Used for every time shown and exported", { editing = true }, trailing = Icons.EDIT)
        return
    }
    Field(name, { name = it; unknown = false }, "Region and city, such as Africa/Nairobi", wrong = unknown)
    if (unknown) Text("No such time zone.", style = Type.BODY)
    val wide = Modifier.fillMaxWidth()
    MainButton("Save", { if (app.settings.chooseZone(name.trim())) editing = false else unknown = true }, wide)
    PlainButton("Use the device's zone", { app.settings.chooseZone(null); name = Zone.id; editing = false }, wide)
}

private fun mayLocateAlways(context: Context) =
    context.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

private fun mayRunLong(context: Context) =
    context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true

private fun version(context: Context) = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()

fun openAppSettings(context: Context) =
    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))

private fun askUnrestricted(context: Context) {
    val ask = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.fromParts("package", context.packageName, null))
    if (mayRunLong(context) || runCatching { context.startActivity(ask) }.isFailure) openAppSettings(context)
}
