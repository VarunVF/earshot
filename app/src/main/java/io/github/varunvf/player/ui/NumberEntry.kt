package io.github.varunvf.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.roundToLong

/** A whole number with buttons to nudge it. Tapping the number lets the user type one. */
@Composable
fun Stepper(
    label: String,
    value: Int,
    range: IntRange,
    onStep: (direction: Int) -> Unit,
    onSet: (Int) -> Unit,
    shown: String = "$value",
    /** What the number counts, such as "%", for the box it's typed into. */
    unit: String = "",
) {
    var typing by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        StepButton(label, more = false, enabled = value > range.first) { onStep(-1) }
        TypedValue(label, shown, Modifier.widthIn(min = 88.dp)) { typing = true }
        StepButton(label, more = true, enabled = value < range.last) { onStep(1) }
    }
    if (typing) NumberDialog(label, value, range, unit, onSet) { typing = false }
}

@Composable
fun StepButton(label: String, more: Boolean, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    IconButton(onClick, modifier, enabled) {
        Icon(
            if (more) EarshotIcons.Plus else EarshotIcons.Minus,
            tint = if (enabled) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outline,
            contentDescription = if (more) "$label: more" else "$label: less",
        )
    }
}

/** A value on a small panel, which shows that it can be tapped. */
@Composable
fun TypedValue(label: String, shown: String, modifier: Modifier = Modifier, quiet: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clickable(onClickLabel = "Type it in", role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "$label, $shown" }
            .padding(horizontal = 4.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            shown,
            style = MaterialTheme.typography.titleSmall,
            color = if (quiet) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}

@Composable
fun NumberDialog(label: String, value: Int, range: IntRange, unit: String, onSet: (Int) -> Unit, onDismiss: () -> Unit) {
    val start = "$value"
    var text by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(start, TextRange(0, start.length))) }
    val number = readWhole(text.text)
    val problem = when {
        text.text.isBlank() || number != null && number in range -> null
        number == null -> "Type a whole number"
        else -> "It has to be from ${range.first} to ${range.last}"
    }
    EntryDialog(
        label,
        canSave = number != null && number in range,
        onSave = { if (number != value) number?.let(onSet) },
        onDismiss,
    ) { focus, save ->
        SelectsOnEntry({ text = text.allSelected() }) { entry ->
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                suffix = if (unit.isEmpty()) null else ({ Text(unit) }),
                // Many number pads have no minus sign.
                trailingIcon = if (range.first >= 0) null else ({
                    TextButton(onClick = {
                        val flipped = if (text.text.trim().startsWith('-')) text.text.trim().drop(1) else "-" + text.text.trim().removePrefix("+")
                        text = TextFieldValue(flipped, TextRange(flipped.length))
                    }) { Text("+/−") }
                }),
                supportingText = { Text(problem ?: "From ${range.first} to ${range.last}") },
                isError = problem != null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { save() }),
                modifier = entry.fillMaxWidth().focusRequester(focus).semantics { contentDescription = label },
            )
        }
    }
}

/** Types a moment in a song, as minutes and seconds because number pads have no colon. */
@Composable
fun TimeDialog(label: String, valueMs: Long, range: LongRange, onSet: (Long) -> Unit, onDismiss: () -> Unit) {
    val startMinutes = "${valueMs / 60_000}"
    val startSeconds = String.format(Locale.ROOT, "%d.%d", valueMs / 1000 % 60, valueMs / 100 % 10)
    var minutes by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(startMinutes, TextRange(0, startMinutes.length))) }
    var seconds by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(startSeconds, TextRange(0, startSeconds.length))) }
    val blank = minutes.text.isBlank() && seconds.text.isBlank()
    val time = if (blank) null else readTime(minutes.text, seconds.text)
    // Compared in tenths, which is as finely as the limits are shown.
    val fits = time != null && time / 100 in range.first / 100..range.last / 100
    val problem = when {
        blank || fits -> null
        time == null -> "Type minutes, and seconds up to 59.9"
        else -> "It has to be from ${formatTenths(range.first)} to ${formatTenths(range.last)}"
    }
    EntryDialog(
        label,
        canSave = fits,
        onSave = { if (minutes.text != startMinutes || seconds.text != startSeconds) time?.let { onSet(it.coerceIn(range)) } },
        onDismiss,
    ) { focus, save ->
        Column {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SelectsOnEntry({ minutes = minutes.allSelected() }) { entry ->
                    OutlinedTextField(
                        value = minutes,
                        onValueChange = { minutes = it },
                        label = { Text("Minutes") },
                        isError = problem != null,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                        modifier = entry.weight(1f).focusRequester(focus),
                    )
                }
                SelectsOnEntry({ seconds = seconds.allSelected() }) { entry ->
                    OutlinedTextField(
                        value = seconds,
                        onValueChange = { seconds = it },
                        label = { Text("Seconds") },
                        isError = problem != null,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { save() }),
                        modifier = entry.weight(1f),
                    )
                }
            }
            Text(
                problem ?: "From ${formatTenths(range.first)} to ${formatTenths(range.last)}",
                style = MaterialTheme.typography.bodySmall,
                color = if (problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp, start = 4.dp),
            )
        }
    }
}

@Composable
private fun EntryDialog(
    title: String,
    canSave: Boolean,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
    field: @Composable (FocusRequester, save: () -> Unit) -> Unit,
) {
    val focus = remember { FocusRequester() }
    val save = {
        if (canSave) {
            onDismiss()
            onSave()
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            field(focus, save)
            LaunchedEffect(Unit) { focus.requestFocus() }
        },
        confirmButton = { TextButton(onClick = save, enabled = canSave) { Text("Set") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Runs [select] each time the user goes into [field], which has to use the modifier it's given. */
@Composable
private fun SelectsOnEntry(select: () -> Unit, field: @Composable (Modifier) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    // A tap puts the cursor where it landed, right after the field gains focus. This comes after that.
    LaunchedEffect(focused) { if (focused) select() }
    field(Modifier.onFocusChanged { focused = it.isFocused })
}

private fun TextFieldValue.allSelected() = copy(selection = TextRange(0, text.length))

/**
 * For a [field] that holds a number as plain text. Going into it selects the whole number, so that typing replaces it.
 * With [on] false, it's like any other field.
 */
@Composable
fun NumberSelected(
    value: String,
    onChange: (String) -> Unit,
    on: Boolean = true,
    field: @Composable (TextFieldValue, (TextFieldValue) -> Unit, Modifier) -> Unit,
) {
    var last by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    // What's typed may be changed before it's kept, such as to leave out letters.
    val shown = if (last.text == value) last else TextFieldValue(value, last.selection)
    SelectsOnEntry({ if (on) last = shown.allSelected() }) { entry ->
        field(shown, { last = it; if (it.text != value) onChange(it.text) }, entry)
    }
}

/** Reads "80", "+3" or "-2", with either kind of minus sign. Null if it isn't a whole number. */
fun readWhole(text: String): Int? = text.trim().replace('−', '-').toIntOrNull()

private val secondsPattern = Regex("\\d{1,5}([.,]\\d*)?|[.,]\\d+")

/** Reads minutes and seconds, where either can be left out. With no minutes, 75 seconds is fine. */
fun readTime(minutes: String, seconds: String): Long? {
    val whole = minutes.trim().ifEmpty { "0" }.takeIf { it.all(Char::isDigit) }?.toIntOrNull() ?: return null
    val rest = seconds.trim().ifEmpty { "0" }.takeIf(secondsPattern::matches)?.replace(',', '.')?.toDoubleOrNull() ?: return null
    if (whole > 0 && rest >= 60) return null
    return whole * 60_000L + (rest * 1000).roundToLong()
}

fun formatTenths(ms: Long): String =
    String.format(Locale.ROOT, "%d:%02d.%d", ms / 60_000, ms / 1000 % 60, ms / 100 % 10)
