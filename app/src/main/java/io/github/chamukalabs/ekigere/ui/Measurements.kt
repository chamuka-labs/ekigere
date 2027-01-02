package io.github.chamukalabs.ekigere.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import io.github.chamukalabs.ekigere.EkigereApp
import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.MeasureMethod
import io.github.chamukalabs.ekigere.core.Measurement
import io.github.chamukalabs.ekigere.data.Store
import java.util.Locale

private const val MAX_METRES = 10_000.0

/** Metres as typed, with a comma or a point. Null when it is not a length. */
fun metresIn(text: String): Double? =
    text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it > 0 && it <= MAX_METRES }

/** Lengths for an area or a photo set: the list so far, and a form that opens when one is added. */
@Composable
fun Measurements(app: EkigereApp, measured: List<Measurement>, areaId: String? = null, photoSetId: String? = null) {
    var adding by remember(areaId, photoSetId) { mutableStateOf(false) }
    Section("Measurements", if (measured.isEmpty()) "none yet" else "${measured.size}")
    measured.forEach { MeasuredRow(app, it) }
    if (!adding) {
        if (measured.isEmpty()) Text("Photos give the shape, a tape gives the size. Measure at least one long and one tall thing.", style = Type.DETAIL)
        PlainButton("Add a measurement", { adding = true }, Modifier.fillMaxWidth(), Icons.RULER)
        return
    }
    val save = { what: String, metres: Double, method: MeasureMethod, give: Double?, by: String ->
        app.settings.measuredBy = by
        app.store.record(Event.Measured(Store.newId(), what, metres, method, areaId, photoSetId, give, by.ifEmpty { null }))
        Unit
    }
    NewMeasurement(app.settings.measuredBy, save) { adding = false }
}

/** Stays open after a save: with a tape in hand there is usually another length to write down. */
@Composable
private fun NewMeasurement(measuredBy: String, onSave: (String, Double, MeasureMethod, Double?, String) -> Unit, onDone: () -> Unit) {
    var what by remember { mutableStateOf("") }
    var length by remember { mutableStateOf("") }
    var method by remember { mutableStateOf(MeasureMethod.TAPE) }
    var give by remember { mutableStateOf("") }
    var by by remember { mutableStateOf(measuredBy) }
    val metres = metresIn(length)
    val uncertainty = metresIn(give)
    val giveWrong = give.isNotBlank() && uncertainty == null
    val wide = Modifier.fillMaxWidth()
    Field(what, { what = it }, "What, such as long wall")
    Field(length, { length = it }, "Metres", wrong = length.isNotBlank() && metres == null, keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal))
    Choices(MeasureMethod.entries, method, { it.label }) { method = it }
    Field(give, { give = it }, "Give or take, in metres, if you know", wrong = giveWrong, keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal))
    Field(by, { by = it }, "Measured by")
    val save = {
        onSave(what.trim(), metres!!, method, uncertainty, by.trim())
        what = ""
        length = ""
        give = ""
    }
    MainButton("Save measurement", save, wide, enabled = what.isNotBlank() && metres != null && !giveWrong)
    PlainButton("Done measuring", onDone, wide)
}

@Composable
private fun MeasuredRow(app: EkigereApp, m: Measurement) {
    var asking by remember(m.id) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(start = Space.S), verticalAlignment = Alignment.CenterVertically) {
        Text(m.what, Modifier.weight(1f), style = Type.BODY)
        val give = m.uncertaintyM?.let { " give or take %.2f".format(Locale.ROOT, it) }.orEmpty()
        Text("%.2f m%s, %s".format(Locale.ROOT, m.metres, give, m.method.label.lowercase()), style = Type.STRONG)
        IconButton(Icons.CLOSE, "Remove ${m.what}", { asking = true })
    }
    if (asking) Confirm("Remove ${m.what}?", "Remove", { app.store.record(Event.MeasurementRemoved(m.id)) }, "Keep it") { asking = false }
}
