package io.github.chamukalabs.ekigere.ui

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
import io.github.chamukalabs.ekigere.core.Zone
import io.github.chamukalabs.ekigere.export.ExportResult
import io.github.chamukalabs.ekigere.export.exportAll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

sealed interface ExportState {
    data object Idle : ExportState
    data class Running(val done: Int, val total: Int) : ExportState
    data class Finished(val result: ExportResult) : ExportState
}

/** Lives with the app, so closing the panel or turning the tablet does not stop an export half way. */
class ExportJob(private val app: EkigereApp) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<ExportState>(ExportState.Idle)
    val state: StateFlow<ExportState> = _state

    fun start(withMedia: Boolean) {
        if (_state.value is ExportState.Running) return
        _state.value = ExportState.Running(0, 0)
        scope.launch {
            val result = exportAll(app, withMedia) { done, total -> _state.value = ExportState.Running(done, total) }
            _state.value = ExportState.Finished(result)
        }
    }
}

@Composable
fun ExportPanel(app: EkigereApp, onRestore: () -> Unit, onClose: () -> Unit) {
    val state by app.exportJob.state.collectAsStateWithLifecycle()
    val records by app.store.state.collectAsStateWithLifecycle()
    val running = state as? ExportState.Running
    var withMedia by remember { mutableStateOf(true) }
    val export = @Composable {
        val label = if (running != null) "Exporting" else if (withMedia) "Export everything" else "Export records only"
        MainButton(label, { app.exportJob.start(withMedia) }, Modifier.fillMaxWidth(), Icons.EXPORT, enabled = running == null)
    }
    Sheet("Export", onClose, footer = { export() }) {
        Text("Copies every walk, area, photo and voice note to Documents/Ekigere on this device. Nothing is sent anywhere.", style = Type.BODY)
        Text("${count(records.walks.size, "walk")}, ${count(records.areas.size, "area")} and ${records.observations.size} photos, notes and markers.", style = Type.DETAIL)
        Text("Times are written for ${Zone.id}. Change it in Settings.", style = Type.DETAIL)
        CheckRow(
            "Include photos and voice notes", withMedia, enabled = running == null,
            detail = "Without them the export is small, but it is not a full copy.",
        ) { withMedia = it }
        running?.let {
            Text(if (it.total == 0) "Preparing" else "${it.done} of ${it.total} files", style = Type.STRONG)
            val share = if (it.total == 0) 0f else it.done.toFloat() / it.total
            LinearProgressIndicator({ share }, Modifier.fillMaxWidth(), color = LandColors.INK, trackColor = LandColors.LINE)
        }
        (state as? ExportState.Finished)?.let { Text(it.result.message, style = Type.STRONG) }
        PlainButton("Check or restore an export", onRestore, Modifier.fillMaxWidth())
    }
}
