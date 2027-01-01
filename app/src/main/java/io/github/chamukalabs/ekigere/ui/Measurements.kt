package io.github.chamukalabs.ekigere.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.chamukalabs.ekigere.EkigereApp
import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.MeasureMethod
import io.github.chamukalabs.ekigere.core.Measurement
import io.github.chamukalabs.ekigere.data.Store
import io.github.chamukalabs.ekigere.ui.capture.BODY
import io.github.chamukalabs.ekigere.ui.capture.BigButton
import io.github.chamukalabs.ekigere.ui.capture.Choice
import io.github.chamukalabs.ekigere.ui.capture.QuietButton

private const val MAX_METRES = 10_000.0
private val GAP = 12.dp

/** Metres as typed, with a comma or a point. Null when it is not a length. */
fun metresIn(text: String): Double? =
    text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it > 0 && it <= MAX_METRES }

/** Lengths for an area or a photo set: the list so far and a form for the next one. */
@Composable
fun Measurements(app: EkigereApp, measured: List<Measurement>, areaId: String? = null, photoSetId: String? = null) {
    var what by remember(areaId, photoSetId) { mutableStateOf("") }
    var length by remember(areaId, photoSetId) { mutableStateOf("") }
    var method by remember(areaId, photoSetId) { mutableStateOf(MeasureMethod.TAPE) }
    val metres = metresIn(length)
    Column(verticalArrangement = Arrangement.spacedBy(GAP)) {
        Text("Measurements", fontSize = BODY, fontWeight = FontWeight.Bold)
        if (measured.isEmpty()) Text("None yet. Photos give the shape, a tape gives the size. Measure at least one long and one tall thing.", fontSize = BODY)
        measured.forEach { MeasuredRow(app, it) }
        val style = TextStyle(fontSize = BODY)
        Row(horizontalArrangement = Arrangement.spacedBy(GAP)) {
            OutlinedTextField(what, { what = it }, Modifier.weight(2f), textStyle = style, label = { Text("What, such as long wall") }, singleLine = true)
            OutlinedTextField(
                length, { length = it }, Modifier.weight(1f), textStyle = style, label = { Text("Metres") }, singleLine = true,
                isError = length.isNotBlank() && metres == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(GAP)) {
            MeasureMethod.entries.forEach { m -> Choice(m.label, m == method) { method = m } }
        }
        BigButton("Save measurement", {
            app.store.record(Event.Measured(Store.newId(), what.trim(), metres!!, method, areaId, photoSetId))
            what = ""
            length = ""
        }, Modifier.fillMaxWidth(), enabled = what.isNotBlank() && metres != null)
    }
}

@Composable
private fun MeasuredRow(app: EkigereApp, m: Measurement) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("${m.what}: ${"%.2f".format(java.util.Locale.ROOT, m.metres)} m, ${m.method.label.lowercase()}", Modifier.weight(1f), fontSize = BODY)
        QuietButton("Remove", { app.store.record(Event.MeasurementRemoved(m.id)) })
    }
}
