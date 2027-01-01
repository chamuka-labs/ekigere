package io.github.chamukalabs.ekigere.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.chamukalabs.ekigere.EkigereApp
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
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            BigButton("Export", app.exportJob::start, enabled = state !is ExportState.Running)
            QuietButton("Close", onClose)
        }
    }
}
