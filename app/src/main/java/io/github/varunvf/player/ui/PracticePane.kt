package io.github.varunvf.player.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.data.Practice
import io.github.varunvf.player.data.Section
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.playback.PracticeState
import io.github.varunvf.player.playback.TapTempo
import java.util.Locale

/** Speed, key and a repeating part, for working on a song. */
@Composable
fun PracticePane(vm: MainViewModel, track: Track, position: () -> Long) {
    val state by vm.practice.state.collectAsStateWithLifecycle()
    val active = state
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        ListItem(
            checked = active != null,
            onCheckedChange = { if (it) vm.practice.start() else vm.practice.stop() },
            supportingContent = {
                Text("Repeats this song or a part of it, at your speed and key. The next song plays normally.")
            },
            trailingContent = { Switch(checked = active != null, onCheckedChange = null) },
        ) { Text("Practice mode") }
        if (active != null) PracticeTools(vm, track, active, position)
    }
}

@Composable
private fun PracticeTools(vm: MainViewModel, track: Track, state: PracticeState, position: () -> Long) {
    val practice = state.practice
    val change = vm.practice::change
    Column(Modifier.padding(horizontal = 16.dp)) {
        Stepper("Speed", "${practice.speed}%", onLess = { change { it.copy(speed = it.speed - 5) } }) {
            change { it.copy(speed = it.speed + 5) }
        }
        Stepper("Key", keyLabel(practice.semitones), onLess = { change { it.copy(semitones = it.semitones - 1) } }) {
            change { it.copy(semitones = it.semitones + 1) }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        LoopTools(vm, track, practice, position)
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        SpeedTrainer(state, change)
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        CountInTools(practice, change)
    }
}

/** Marks where the loop starts and ends, and keeps named ones. */
@Composable
private fun LoopTools(vm: MainViewModel, track: Track, practice: Practice, position: () -> Long) {
    val sections by remember(track.id) { vm.sectionsFor(track.id) }.collectAsStateWithLifecycle(emptyList())
    var naming by remember { mutableStateOf<Section?>(null) }
    val change = vm.practice::change
    val start = practice.loopStartMs
    val end = practice.loopEndMs

    Text("Loop", style = MaterialTheme.typography.titleSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = {
            val at = position()
            // Starting after the old end means a new loop, so the end has to be set again.
            change { it.copy(loopStartMs = at) }
        }) { Text("Start here (A)") }
        OutlinedButton(onClick = {
            val at = position()
            change { it.copy(loopEndMs = at) }
        }) { Text("End here (B)") }
        if (start != null || end != null) {
            TextButton(onClick = { change { it.copy(loopStartMs = null, loopEndMs = null) } }) { Text("Clear") }
        }
    }
    if (start != null) {
        Stepper("Start", formatTenths(start), onLess = { change { it.copy(loopStartMs = start - NUDGE_MS) } }) {
            change { it.copy(loopStartMs = start + NUDGE_MS) }
        }
    }
    if (end != null) {
        Stepper("End", formatTenths(end), onLess = { change { it.copy(loopEndMs = end - NUDGE_MS) } }) {
            change { it.copy(loopEndMs = end + NUDGE_MS) }
        }
    }
    if (end != null) {
        TextButton(onClick = { naming = Section(0, track.id, "", start ?: 0, end) }) { Text("Save as a section") }
    }
    if (sections.isNotEmpty()) Text("Sections", style = MaterialTheme.typography.titleSmall)
    for (section in sections) {
        val current = section.startMs == (start ?: 0L) && section.endMs == end
        ListItem(
            onClick = {
                change { it.copy(loopStartMs = section.startMs, loopEndMs = section.endMs) }
                vm.practice.goToLoopStart()
            },
            supportingContent = { Text("${formatPosition(section.startMs)} to ${formatPosition(section.endMs)}") },
            trailingContent = {
                OverflowMenu(
                    buildList {
                        add("Rename" to { naming = section })
                        if (end != null && !current) {
                            add("Move to the current loop" to { vm.saveSection(section.copy(startMs = start ?: 0, endMs = end)) })
                        }
                        add("Delete" to { vm.deleteSection(section) })
                    },
                    description = "Options for ${section.name}",
                )
            },
        ) {
            Text(
                section.name,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
    naming?.let { SectionNameDialog(it, onSave = vm::saveSection, onDismiss = { naming = null }) }
}

@Composable
private fun SpeedTrainer(state: PracticeState, change: ((Practice) -> Practice) -> Unit) {
    val practice = state.practice
    ToggleRow("Speed trainer", practice.trainer) { on ->
        change { it.copy(trainer = on, trainerTarget = maxOf(it.trainerTarget, it.speed)) }
    }
    if (!practice.trainer) {
        Text("Speeds up a little as the loop repeats", color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    Text(
        if (practice.trainerTarget <= practice.speed) "Set a target above ${practice.speed}% to speed up"
        else "Now at ${state.speed}%, after ${times(state.repeatsDone)}",
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Stepper("Up to", "${practice.trainerTarget}%", onLess = { change { it.copy(trainerTarget = it.trainerTarget - 5) } }) {
        change { it.copy(trainerTarget = it.trainerTarget + 5) }
    }
    Stepper("Faster by", "${practice.trainerStep}%", onLess = { change { it.copy(trainerStep = it.trainerStep - 1) } }) {
        change { it.copy(trainerStep = it.trainerStep + 1) }
    }
    Stepper(
        "After every",
        times(practice.trainerRepeats),
        onLess = { change { it.copy(trainerRepeats = it.trainerRepeats - 1) } },
    ) { change { it.copy(trainerRepeats = it.trainerRepeats + 1) } }
}

@Composable
private fun CountInTools(practice: Practice, change: ((Practice) -> Practice) -> Unit) {
    ToggleRow("Count-in", practice.countInBeats > 0) { on -> change { it.copy(countInBeats = if (on) 4 else 0) } }
    if (practice.countInBeats == 0) {
        Text("Clicks before each repeat", color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val taps = remember { TapTempo() }
    Stepper(
        "Beats",
        "${practice.countInBeats}",
        onLess = { change { it.copy(countInBeats = (it.countInBeats - 1).coerceAtLeast(1)) } },
    ) { change { it.copy(countInBeats = (it.countInBeats + 1).coerceAtMost(16)) } }
    Stepper("Song's tempo", "${practice.bpm} bpm", onLess = { change { it.copy(bpm = it.bpm - 1) } }) {
        change { it.copy(bpm = it.bpm + 1) }
    }
    OutlinedButton(onClick = {
        taps.tap(SystemClock.elapsedRealtime())?.let { tapped ->
            // Tapping along to slowed-down music gives the slower tempo.
            change { it.copy(bpm = tapped * 100 / it.speed) }
        }
    }) { Text("Tap the beat") }
}

@Composable
private fun ToggleRow(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = onChange)
    }
}

@Composable
private fun Stepper(label: String, value: String, onLess: () -> Unit, onMore: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        IconButton(onClick = onLess) { Icon(Icons.Filled.Remove, contentDescription = "$label: less") }
        Text(value, textAlign = TextAlign.Center, modifier = Modifier.widthIn(min = 88.dp))
        IconButton(onClick = onMore) { Icon(Icons.Filled.Add, contentDescription = "$label: more") }
    }
}

@Composable
private fun SectionNameDialog(section: Section, onSave: (Section) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(section.name) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (section.id == 0L) "Save as a section" else "Rename section") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Name, such as Bridge") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    onSave(section.copy(name = name.trim()))
                },
                enabled = name.isNotBlank(),
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private const val NUDGE_MS = 100L

private fun times(n: Int) = if (n == 1) "1 repeat" else "$n repeats"

private fun keyLabel(semitones: Int): String = when {
    semitones == 0 -> "Original"
    semitones > 0 -> "+$semitones"
    else -> "−${-semitones}"
}

private fun formatTenths(ms: Long): String =
    String.format(Locale.ROOT, "%d:%02d.%d", ms / 60_000, ms / 1000 % 60, ms / 100 % 10)
