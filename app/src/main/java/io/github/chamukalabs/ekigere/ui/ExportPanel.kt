package io.github.chamukalabs.ekigere.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.chamukalabs.ekigere.EkigereApp
import io.github.chamukalabs.ekigere.core.Zone
import io.github.chamukalabs.ekigere.export.ExportResult
import io.github.chamukalabs.ekigere.export.exportAll
import io.github.chamukalabs.ekigere.ui.capture.BigButton
import io.github.chamukalabs.ekigere.ui.capture.QuietButton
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

    fun start() {
        if (_state.value is ExportState.Running) return
        _state.value = ExportState.Running(0, 0)
        scope.launch {
            val result = exportAll(app) { done, total -> _state.value = ExportState.Running(done, total) }
            _state.value = ExportState.Finished(result)
        }
    }
}

@Composable
fun ExportPanel(app: EkigereApp, onClose: () -> Unit) {
    val state by app.exportJob.state.collectAsStateWithLifecycle()
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Export everything", style = MaterialTheme.typography.headlineSmall)
        val text = when (val now = state) {
            ExportState.Idle -> "Copies every walk, area, photo and voice note to Documents/Ekigere. Nothing leaves the tablet."
            is ExportState.Running -> if (now.total == 0) "Preparing" else "${now.done} of ${now.total} files"
            is ExportState.Finished -> now.result.message
        }
        Text(text, style = MaterialTheme.typography.titleLarge)
        if (state is ExportState.Running) LinearProgressIndicator()
        // A change half way would give one export two zones.
        if (state !is ExportState.Running) ZoneChoice(app)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            BigButton("Export", app.exportJob::start, enabled = state !is ExportState.Running)
            QuietButton("Close", onClose)
        }
    }
}

/** A device often has the wrong zone, and then every time in the export is hours off. */
@Composable
private fun ZoneChoice(app: EkigereApp) {
    var editing by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf(Zone.id) }
    var unknown by remember { mutableStateOf(false) }
    if (!editing) {
        Text("Times are shown for ${Zone.id}.", style = MaterialTheme.typography.titleLarge)
        QuietButton("Change time zone", { editing = true })
        return
    }
    OutlinedTextField(
        name, { name = it; unknown = false }, label = { Text("Region and city, such as Africa/Nairobi") }, singleLine = true, isError = unknown,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        BigButton("Save", { if (app.settings.chooseZone(name.trim())) editing = false else unknown = true })
        QuietButton("Use the device's zone", { app.settings.chooseZone(null); name = Zone.id; editing = false })
    }
}
