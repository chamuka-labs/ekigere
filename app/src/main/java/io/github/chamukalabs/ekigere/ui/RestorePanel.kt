package io.github.chamukalabs.ekigere.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.chamukalabs.ekigere.EkigereApp
import io.github.chamukalabs.ekigere.core.LandState
import io.github.chamukalabs.ekigere.core.ObservationKind
import io.github.chamukalabs.ekigere.restore.Comparison
import io.github.chamukalabs.ekigere.restore.ExportContents
import io.github.chamukalabs.ekigere.restore.Standing
import io.github.chamukalabs.ekigere.restore.TreeExportSource
import io.github.chamukalabs.ekigere.restore.compare
import io.github.chamukalabs.ekigere.restore.readExport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

private const val NAMES_SHOWN = 8

sealed interface RestoreState {
    data object Idle : RestoreState
    data object Reading : RestoreState
    data class Checked(val folder: Uri, val contents: ExportContents, val comparison: Comparison, val canRestore: Boolean) : RestoreState
    data class Running(val done: Int, val total: Int) : RestoreState
    data class Finished(val message: String) : RestoreState
}

/** Lives with the app, so closing the panel does not stop a restore half way. */
class RestoreJob(private val app: EkigereApp) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<RestoreState>(RestoreState.Idle)
    val state: StateFlow<RestoreState> = _state

    private val working get() = _state.value is RestoreState.Reading || _state.value is RestoreState.Running

    fun check(folder: Uri) {
        if (working) return
        _state.value = RestoreState.Reading
        scope.launch {
            _state.value = runCatching {
                val contents = readExport(TreeExportSource(app.contentResolver, folder))
                val comparison = compare(contents.events, app.store.events())
                RestoreState.Checked(folder, contents, comparison, contents.whole && app.store.restorer.isEmpty())
            }.getOrElse { RestoreState.Finished("That folder could not be read. ${it.message.orEmpty()}") }
        }
    }

    fun restore(checked: RestoreState.Checked) {
        if (working) return
        _state.value = RestoreState.Running(0, checked.contents.media.size)
        scope.launch {
            // Taken over first: a device that dies right after the records land must already answer to the old name.
            val previous = app.settings.sourceKey
            checked.contents.sourceKey?.let(app.settings::takeOverSourceKey)
            _state.value = runCatching {
                app.store.restorer.restore(checked.contents, TreeExportSource(app.contentResolver, checked.folder)) { done, total ->
                    _state.value = RestoreState.Running(done, total)
                }
                app.store.reload()
                RestoreState.Finished("Restored. Check the walks and areas on the map, then stop recording on the old device.")
            }.getOrElse {
                app.settings.takeOverSourceKey(previous)
                RestoreState.Finished("Nothing was restored. ${it.message.orEmpty()}")
            }
        }
    }
}

private fun holds(contents: ExportContents): String {
    val state = LandState.of(contents.events)
    val kinds = state.observations.values.groupingBy { it.kind }.eachCount()
    return listOf(
        count(state.walks.size, "walk"), count(state.areas.size, "area"), count(kinds[ObservationKind.MARKER] ?: 0, "marker"),
        count(kinds[ObservationKind.PHOTO] ?: 0, "photo"), count(kinds[ObservationKind.VOICE] ?: 0, "voice note"),
        count(state.measurements.size, "measurement"),
    ).joinToString(", ")
}

private fun named(names: List<String>) =
    names.take(NAMES_SHOWN).joinToString(", ") + if (names.size > NAMES_SHOWN) " and ${names.size - NAMES_SHOWN} more" else ""

private fun standingText(c: Comparison): String = when (c.standing) {
    Standing.EMPTY_HERE -> "This device has no records, so it can take these."
    Standing.SAME -> "This device already has exactly these records."
    Standing.EXPORT_OLDER -> "This device has everything in the export, and ${count(c.onlyHere, "newer record")}, on: ${named(c.changedHere)}."
    Standing.EXPORT_NEWER -> "The export has ${count(c.onlyInExport, "record")} this device does not."
    Standing.BOTH_CHANGED -> "Each has records the other lacks: ${c.onlyInExport} only in the export, ${c.onlyHere} only here." +
        if (c.changedInBoth.isEmpty()) "" else " Changed in both: ${named(c.changedInBoth)}."
    Standing.UNRELATED -> "These records have nothing in common with the ones on this device."
}

@Composable
fun RestorePanel(app: EkigereApp, onBack: () -> Unit, onClose: () -> Unit) {
    val state by app.restoreJob.state.collectAsStateWithLifecycle()
    var asking by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(app.restoreJob::check) }
    val busy = state is RestoreState.Reading || state is RestoreState.Running
    val checked = state as? RestoreState.Checked
    val pick = @Composable {
        MainButton("Choose an export folder", { picker.launch(null) }, Modifier.fillMaxWidth(), Icons.EXPORT, enabled = !busy)
    }
    Sheet("Check or restore", onClose, onBack = onBack, footer = { pick() }) {
        Text("Choose one dated folder from Documents/Ekigere. Checking changes nothing. Restoring works only on a device with no records.", style = Type.BODY)
        when (val s = state) {
            RestoreState.Idle -> Unit
            RestoreState.Reading -> Text("Reading and checking every file", style = Type.STRONG)
            is RestoreState.Running -> {
                Text(if (s.total == 0) "Restoring" else "${s.done} of ${s.total} files", style = Type.STRONG)
                LinearProgressIndicator({ if (s.total == 0) 0f else s.done.toFloat() / s.total }, Modifier.fillMaxWidth(), color = LandColors.INK, trackColor = LandColors.LINE)
            }
            is RestoreState.Finished -> Text(s.message, style = Type.STRONG)
            is RestoreState.Checked -> {
                Text(if (s.contents.whole) "The records in this export are whole." else "This export is NOT whole.", style = Type.STRONG)
                s.contents.problems.forEach { Text(it.text, style = Type.BODY) }
                if (s.contents.whole) {
                    Text("It holds ${holds(s.contents)}.", style = Type.BODY)
                    Text(standingText(s.comparison), style = Type.BODY)
                }
                if (s.canRestore) MainButton("Restore onto this device", { asking = true }, Modifier.fillMaxWidth())
            }
        }
    }
    if (asking && checked != null) {
        val without = checked.contents.withheld + checked.contents.missing + checked.contents.damaged
        val warning = if (without == 0) "" else " ${count(without, "photo or voice note file")} will be absent. Use a full export if you have one."
        Confirm(
            "Restore these records here? Only do this if this device replaces the one that made the export.$warning",
            "Restore", { app.restoreJob.restore(checked) },
        ) { asking = false }
    }
}
