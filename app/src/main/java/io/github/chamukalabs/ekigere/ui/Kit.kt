package io.github.chamukalabs.ekigere.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.ui.semantics.Role
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Every button, text size and gap of the app. A screen takes them from here and defines none of its own. */
object Type {
    val TITLE = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.Bold, color = LandColors.INK)
    val SECTION = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold, color = LandColors.INK)
    val BODY = TextStyle(fontSize = 19.sp, lineHeight = 26.sp, color = LandColors.INK)
    val STRONG = BODY.copy(fontWeight = FontWeight.SemiBold)
    val DETAIL = TextStyle(fontSize = 17.sp, lineHeight = 23.sp, color = LandColors.MUTED)
    val SMALL = TextStyle(fontSize = 15.sp, lineHeight = 19.sp, color = LandColors.INK)
}

object Space {
    val S = 8.dp
    val M = 12.dp
    val L = 20.dp
    val XL = 28.dp
}

/** For a thumb while walking. Used for everything that records. */
val TOUCH = 72.dp

/** For choices made while standing still. */
val TOUCH_STILL = 56.dp
val CORNER = RoundedCornerShape(16.dp)
private val ICON = 26.dp

/** "1 walk", "2 walks". */
fun count(n: Int, one: String) = if (n == 1) "1 $one" else "$n ${one}s"

/** The one thing to do next on a screen. */
@Composable
fun MainButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    container: Color = LandColors.INK,
) {
    val content = if (container == LandColors.INK || container == LandColors.AVOID) LandColors.PAPER else LandColors.INK
    FilledButton(text, onClick, modifier, icon, enabled, ButtonColors(container, content), null)
}

/** Everything else that can be pressed. */
@Composable
fun PlainButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true) =
    FilledButton(text, onClick, modifier, icon, enabled, ButtonColors(LandColors.PAPER, LandColors.INK), BorderStroke(1.5.dp, LandColors.LINE))

private class ButtonColors(val container: Color, val content: Color)

@Composable
private fun FilledButton(text: String, onClick: () -> Unit, modifier: Modifier, icon: ImageVector?, enabled: Boolean, colors: ButtonColors, border: BorderStroke?) {
    Button(
        onClick, modifier.heightIn(min = TOUCH), enabled = enabled, shape = CORNER, border = border,
        colors = ButtonDefaults.buttonColors(
            containerColor = colors.container, contentColor = colors.content,
            disabledContainerColor = LandColors.LINE, disabledContentColor = LandColors.MUTED,
        ),
        contentPadding = PaddingValues(horizontal = Space.L, vertical = Space.S),
    ) {
        icon?.let { Icon(it, null, Modifier.padding(end = Space.M).size(ICON)) }
        Text(text, style = Type.STRONG.copy(color = Color.Unspecified), textAlign = TextAlign.Center)
    }
}

@Composable
fun IconButton(icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(onClick, modifier.size(TOUCH_STILL).semantics { contentDescription = description }, shape = CORNER, color = LandColors.PAPER, contentColor = LandColors.INK) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(ICON)) }
    }
}

/** An icon over a short word, for places that are used often but are not the main thing. */
@Composable
fun Tile(text: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier, on: Boolean = false, enabled: Boolean = true, onColor: Color = LandColors.LINE) {
    Surface(
        onClick, modifier.heightIn(min = TOUCH), enabled = enabled, shape = CORNER,
        color = if (on) onColor else LandColors.PAPER, contentColor = if (enabled) LandColors.INK else LandColors.MUTED,
    ) {
        Column(Modifier.padding(Space.S), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
            Icon(icon, null, Modifier.size(ICON))
            Text(text, style = Type.SMALL.copy(color = Color.Unspecified, fontWeight = FontWeight.SemiBold), textAlign = TextAlign.Center, maxLines = 1)
        }
    }
}

/** One thing in a list that opens when pressed. */
@Composable
fun ListRow(title: String, detail: String?, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, trailing: ImageVector? = Icons.NEXT, on: Boolean = false) {
    Surface(onClick, modifier.fillMaxWidth().heightIn(min = TOUCH), shape = CORNER, color = if (on) LandColors.LINE else LandColors.PAPER, contentColor = LandColors.INK) {
        Row(Modifier.padding(horizontal = Space.S, vertical = Space.S), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.M)) {
            icon?.let { Icon(it, null, Modifier.size(ICON)) }
            Column(Modifier.weight(1f)) {
                Text(title, style = Type.STRONG)
                detail?.let { Text(it, style = Type.DETAIL) }
            }
            trailing?.let { Icon(it, null, Modifier.size(ICON), tint = LandColors.MUTED) }
        }
    }
}

/** One of a few; the chosen one is filled. */
@Composable
fun <T> Choices(options: List<T>, chosen: T?, label: (T) -> String, onPick: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.S), verticalArrangement = Arrangement.spacedBy(Space.S)) {
        options.forEach { Pill(label(it), it == chosen) { onPick(it) } }
    }
}

@Composable
fun Pill(text: String, on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        selected = on, onClick = onClick, modifier = modifier.heightIn(min = TOUCH_STILL), shape = CORNER,
        color = if (on) LandColors.BRAND_BLUE else LandColors.PAPER, contentColor = LandColors.INK,
        border = BorderStroke(1.5.dp, if (on) LandColors.BRAND_BLUE else LandColors.LINE),
    ) {
        Box(Modifier.padding(horizontal = Space.L), contentAlignment = Alignment.Center) { Text(text, style = if (on) Type.STRONG else Type.BODY) }
    }
}

@Composable
fun Field(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, lines: Boolean = false, wrong: Boolean = false, keyboard: KeyboardOptions = KeyboardOptions.Default) {
    OutlinedTextField(
        value, onChange, modifier.fillMaxWidth(), textStyle = Type.BODY, label = { Text(label) }, singleLine = !lines, isError = wrong,
        keyboardOptions = keyboard, shape = CORNER,
    )
}

/** A number with what it counts under it. */
@Composable
fun Fact(number: String, what: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(number, style = Type.TITLE)
        Text(what, style = Type.DETAIL)
    }
}

@Composable
fun Section(title: String, detail: String? = null) {
    Row(Modifier.fillMaxWidth().padding(top = Space.M), verticalAlignment = Alignment.Bottom) {
        Text(title, Modifier.weight(1f).semantics { heading() }, style = Type.SECTION)
        detail?.let { Text(it, style = Type.DETAIL) }
    }
}

/**
 * A panel beside the map. The title and the way out stay put while the rest scrolls, and [footer] keeps the next step in
 * reach. Without [onClose] the panel can only be left through its own buttons.
 */
@Composable
fun Sheet(
    title: String,
    onClose: (() -> Unit)?,
    detail: String? = null,
    onBack: (() -> Unit)? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    body: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(onBack != null) { onBack?.invoke() }
    Column(Modifier.background(LandColors.PAPER)) {
        Row(Modifier.fillMaxWidth().padding(start = if (onBack == null) Space.L else Space.S, end = Space.S, top = Space.S, bottom = Space.S), verticalAlignment = Alignment.CenterVertically) {
            onBack?.let { IconButton(Icons.BACK, "Back", it) }
            Column(Modifier.weight(1f).heightIn(min = TOUCH_STILL), verticalArrangement = Arrangement.Center) {
                Text(title, Modifier.semantics { heading() }, style = Type.TITLE)
                detail?.let { Text(it, style = Type.DETAIL) }
            }
            onClose?.let { IconButton(Icons.CLOSE, "Close", it) }
        }
        HorizontalDivider(color = LandColors.LINE)
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(Space.L),
            verticalArrangement = Arrangement.spacedBy(Space.M), content = body,
        )
        footer?.let {
            HorizontalDivider(color = LandColors.LINE)
            Column(Modifier.fillMaxWidth().padding(Space.M), verticalArrangement = Arrangement.spacedBy(Space.S), content = it)
        }
    }
}

@Composable
fun Confirm(question: String, yes: String, onYes: () -> Unit, no: String = "Go back", onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = CORNER,
        text = { Text(question, style = Type.BODY) },
        confirmButton = { MainButton(yes, { onDismiss(); onYes() }) },
        dismissButton = { PlainButton(no, onDismiss) },
    )
}

@Composable
fun CheckRow(text: String, done: Boolean, enabled: Boolean = true, detail: String? = null, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = TOUCH_STILL).toggleable(done, enabled = enabled, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.M),
    ) {
        Checkbox(done, null, enabled = enabled)
        Column {
            Text(text, style = Type.BODY)
            detail?.let { Text(it, style = Type.DETAIL) }
        }
    }
}
