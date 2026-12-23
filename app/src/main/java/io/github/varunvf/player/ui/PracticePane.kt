package io.github.varunvf.player.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.data.Practice
import io.github.varunvf.player.data.Section
import io.github.varunvf.player.data.TempoAndKey
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.playback.PracticeController
import io.github.varunvf.player.playback.PracticeState
import io.github.varunvf.player.playback.TapTempo
import java.util.Locale

/** Speed, key and a repeating part, for working on a song. */
@Composable
fun PracticePane(vm: MainViewModel, track: Track, position: () -> Long) {
    val state by vm.practice.state.collectAsStateWithLifecycle()
    val active = state
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .toggleable(active != null, role = Role.Switch) { if (it) vm.practice.start() else vm.practice.stop() }
                .semantics { contentDescription = "Practice mode" }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CoverArt(track, size = 44.dp, corner = 10.dp)
            Column(Modifier.weight(1f)) {
                Text(track.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    track.artist ?: "Unknown artist",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            EarshotSwitch(active != null)
        }
        if (active != null) {
            PracticeTools(vm, track, active, position)
        } else {
            Text(
                "Repeats this song or a part of it, at your speed and key. The next song plays normally.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 16.dp),
            )
            MainButton("Start practising", vm.practice::start, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun PracticeTools(vm: MainViewModel, track: Track, state: PracticeState, position: () -> Long) {
    val practice = state.practice
    val change = vm.practice::change
    val sections by remember(track.id) { vm.sectionsFor(track.id) }.collectAsStateWithLifecycle(emptyList())
    val tags by produceState(TempoAndKey(), track.uri, track.sizeBytes) { value = vm.tempoAndKey(track) }
    val waveform by produceState<ByteArray?>(null, track.uri, track.sizeBytes) { value = vm.waveform(track) }
    val parts = practice.playing(track.durationMs)

    Waveform(
        levels = waveform,
        durationMs = track.durationMs,
        position = position,
        parts = parts,
        sections = sections,
        onSeek = vm.player::seekTo,
        onMoveStart = { at -> change { it.copy(loopStartMs = at) } },
        onMoveEnd = { at -> change { it.copy(loopEndMs = at) } },
        modifier = Modifier.padding(top = 8.dp, bottom = 6.dp),
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Hint(loopLabel(practice, sections), Modifier.weight(1f))
        Hint(repeatLabel(state))
    }
    LoopTools(vm, track, practice, sections, position)
    Heading("Speed")
    Panel {
        Stepper("Speed", "${practice.speed}%", onLess = { change { it.copy(speed = it.speed - 5) } }) {
            change { it.copy(speed = it.speed + 5) }
        }
        SpeedTrainer(state, change)
    }
    Heading("Key")
    Panel { KeyTools(vm, practice, tags, change) }
    Heading("Before each repeat")
    Panel { BeforeEachRepeat(practice, tags, change) }
    Spacer(Modifier.height(16.dp))
}

@Composable
private fun Heading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 18.dp, bottom = 8.dp).semantics { heading() },
    )
}

/** A group of settings that belong together. */
@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(18.dp))
            .padding(horizontal = 14.dp, vertical = 6.dp),
        content = content,
    )
}

@Composable
private fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
}

/** A small button for something done while the song plays. */
@Composable
private fun Tap(text: String, onClick: () -> Unit, strong: Boolean = false) {
    FilledTonalButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 16.dp),
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = if (strong) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = if (strong) MaterialTheme.colorScheme.onSecondary else MaterialTheme.colorScheme.onSurface,
        ),
    ) { Text(text) }
}

/** The parts that repeat, or none when it's the whole song. */
private fun Practice.playing(durationMs: Long): List<LongRange> = when {
    partList.isNotEmpty() -> partList
    loopStartMs == null && loopEndMs == null -> emptyList()
    else -> listOf((loopStartMs ?: 0)..(loopEndMs ?: durationMs))
}

private val Section.range get() = startMs..endMs

private fun loopLabel(practice: Practice, sections: List<Section>): String {
    val parts = practice.playing(Long.MAX_VALUE)
    if (parts.isEmpty()) return "Repeating the whole song"
    val names = parts.map { part -> sections.firstOrNull { it.range == part }?.name }
    val what = if (names.any { it == null }) "" else names.joinToString(" + ") + " · "
    val end = practice.loopEndMs?.let(::formatPosition) ?: "the end"
    return "Looping $what${formatPosition(practice.loopStartMs ?: 0)} – $end"
}

private fun repeatLabel(state: PracticeState): String {
    val practice = state.practice
    val climbing = practice.trainer && state.speed < practice.trainerTarget
    return if (climbing) "Repeat ${state.repeatsDone % practice.trainerRepeats + 1} of ${practice.trainerRepeats}" else "Repeat ${state.repeatsDone + 1}"
}

/** Marks where the loop starts and ends, and keeps named parts of the song. */
@Composable
private fun LoopTools(vm: MainViewModel, track: Track, practice: Practice, sections: List<Section>, position: () -> Long) {
    var naming by remember { mutableStateOf<Section?>(null) }
    // The section picked last, so that moving the loop's edges can move it too.
    var picked by remember { mutableStateOf<Long?>(null) }
    var marking by remember { mutableStateOf<Long?>(null) }
    val change = vm.practice::change
    val start = practice.loopStartMs
    val end = practice.loopEndMs
    val playing = practice.playing(track.durationMs)

    FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Tap("Start (A)", {
            val at = position()
            // Starting after the old end means a new loop, so the end has to be set again.
            change { it.copy(loopStartMs = at) }
        })
        Tap("End (B)", {
            val at = position()
            change { it.copy(loopEndMs = at) }
        })
        Tap("Again", vm.practice::again)
        if (start != null || end != null) {
            TextButton(onClick = { change { it.withParts(emptyList()) } }) { Text("Clear") }
        }
    }
    if (start != null || end != null) {
        Spacer(Modifier.height(8.dp))
        Panel {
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
        }
    }
    if (end != null && practice.parts == null && sections.none { it.range == (start ?: 0)..end }) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { naming = Section(0, track.id, "", start ?: 0, end) }) { Text("Save as a section") }
            sections.firstOrNull { it.id == picked }?.let { section ->
                TextButton(onClick = { vm.saveSection(section.copy(startMs = start ?: 0, endMs = end)) }) { Text("Move ${section.name} here") }
            }
        }
    }

    Heading("Sections")
    val from = marking
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        /** Saves what has played since the last tap, if it's long enough to be a section. */
        fun finish(at: Long) {
            if (from == null || at < from + PracticeController.SHORTEST_LOOP_MS) return
            vm.saveSection(Section(0, track.id, newSectionName(sections), from, at))
        }
        if (from == null) {
            Tap("Mark sections as it plays", { marking = position() })
        } else {
            Tap("Next section", { position().let { finish(it); marking = it } }, strong = true)
            Tap("Finish", { finish(position()); marking = null })
        }
    }
    Hint(
        when {
            from != null -> "Marking from ${formatPosition(from)}. Tap where the next section starts"
            sections.size > 1 -> "Tap a section to loop it. Tick several to play them in a row"
            else -> "Name the verse or the solo to come back to it"
        },
    )
    for (section in sections) {
        val on = section.range in playing
        ListItem(
            onClick = {
                picked = section.id
                change { it.withParts(listOf(section.range)) }
                vm.practice.goToLoopStart()
            },
            supportingContent = { Text("${formatPosition(section.startMs)} to ${formatPosition(section.endMs)}") },
            leadingContent = {
                Checkbox(
                    checked = on,
                    onCheckedChange = { add ->
                        val others = sections.map { it.range }.filter { it in playing && it != section.range }
                        change { it.withParts(if (add) others + listOf(section.range) else others) }
                    },
                    colors = CheckboxDefaults.colors(
                        checkedColor = MaterialTheme.colorScheme.secondary,
                        checkmarkColor = MaterialTheme.colorScheme.onSecondary,
                    ),
                    modifier = Modifier.semantics { contentDescription = "Loop ${section.name}" },
                )
            },
            trailingContent = {
                OverflowMenu(
                    listOf("Rename" to { naming = section }, "Delete" to { vm.deleteSection(section) }),
                    description = "Options for ${section.name}",
                )
            },
        ) {
            Text(
                section.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (on) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
    naming?.let { SectionNameDialog(it, onSave = vm::saveSection, onDismiss = { naming = null }) }
}

private fun newSectionName(sections: List<Section>): String =
    generateSequence(sections.size + 1) { it + 1 }.map { "Section $it" }.first { name -> sections.none { it.name == name } }

@Composable
private fun SpeedTrainer(state: PracticeState, change: ((Practice) -> Practice) -> Unit) {
    val practice = state.practice
    ToggleRow("Speed trainer", practice.trainer) { on ->
        change { it.copy(trainer = on, trainerTarget = maxOf(it.trainerTarget, it.speed)) }
    }
    if (!practice.trainer) {
        Hint("Speeds up a little as the loop repeats", Modifier.padding(bottom = 8.dp))
        return
    }
    val climb = practice.trainerTarget - practice.speed
    if (climb > 0) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Hint("${practice.speed}%")
            LinearProgressIndicator(
                progress = { (state.speed - practice.speed).toFloat() / climb },
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                drawStopIndicator = {},
                modifier = Modifier.weight(1f),
            )
            Hint("${practice.trainerTarget}%")
        }
    }
    Hint(
        if (climb <= 0) "Set a target above ${practice.speed}% to speed up"
        else "Now ${state.speed}%. Tap Again if a repeat went wrong, and it won't count",
        Modifier.padding(top = 4.dp),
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
private fun KeyTools(vm: MainViewModel, practice: Practice, tags: TempoAndKey, change: ((Practice) -> Practice) -> Unit) {
    Stepper("Key", keyLabel(practice.semitones), onLess = { change { it.copy(semitones = it.semitones - 1) } }) {
        change { it.copy(semitones = it.semitones + 1) }
    }
    tags.key?.let { key ->
        Hint(
            if (practice.semitones == 0) "The song is in $key" else "${semitones(practice.semitones)}, sounds in ${key.shifted(practice.semitones)}",
        )
    }
    Stepper("Fine tuning", centsLabel(practice.cents), onLess = { change { it.copy(cents = it.cents - CENTS_STEP) } }) {
        change { it.copy(cents = it.cents + CENTS_STEP) }
    }

    val playing by vm.referenceTone.playing.collectAsStateWithLifecycle()
    val hz by vm.tuningHz.collectAsStateWithLifecycle()
    DisposableEffect(Unit) { onDispose { vm.referenceTone.stop() } }
    Stepper("Tuning note", "A = $hz Hz", onLess = { vm.setTuningHz(hz - 1) }) { vm.setTuningHz(hz + 1) }
    Tap(
        if (playing) "Stop the note" else "Play the note",
        { if (playing) vm.referenceTone.stop() else vm.referenceTone.start(hz) },
        strong = playing,
    )
}

@Composable
private fun BeforeEachRepeat(practice: Practice, tags: TempoAndKey, change: ((Practice) -> Practice) -> Unit) {
    Stepper(
        "Gap",
        if (practice.gapMs == 0) "None" else "${practice.gapMs / 1000} s",
        onLess = { change { it.copy(gapMs = it.gapMs - 1000) } },
    ) { change { it.copy(gapMs = it.gapMs + 1000) } }
    ToggleRow("Count-in", practice.countInBeats > 0) { on -> change { it.copy(countInBeats = if (on) 4 else 0) } }
    if (practice.countInBeats == 0) return
    val taps = remember { TapTempo() }
    Stepper(
        "Clicks",
        "${practice.countInBeats}",
        onLess = { change { it.copy(countInBeats = (it.countInBeats - 1).coerceAtLeast(1)) } },
    ) { change { it.copy(countInBeats = (it.countInBeats + 1).coerceAtMost(16)) } }
    Stepper("Song's tempo", "${practice.bpm} bpm", onLess = { change { it.copy(bpm = it.bpm - 1) } }) {
        change { it.copy(bpm = it.bpm + 1) }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Tap("Tap the beat", {
            taps.tap(SystemClock.elapsedRealtime())?.let { tapped ->
                // Tapping along to slowed-down music gives the slower tempo.
                change { it.copy(bpm = tapped * 100 / it.speed) }
            }
        })
        tags.bpm?.takeIf { it != practice.bpm }?.let { bpm ->
            TextButton(onClick = { change { it.copy(bpm = bpm) } }) { Text("Use $bpm from the file") }
        }
    }
}

@Composable
private fun ToggleRow(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        EarshotSwitch(on, onChange)
    }
}

@Composable
private fun Stepper(label: String, value: String, onLess: () -> Unit, onMore: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        IconButton(onClick = onLess) { Icon(EarshotIcons.Minus, tint = MaterialTheme.colorScheme.secondary, contentDescription = "$label: less") }
        Text(value, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center, modifier = Modifier.widthIn(min = 88.dp))
        IconButton(onClick = onMore) { Icon(EarshotIcons.Plus, tint = MaterialTheme.colorScheme.secondary, contentDescription = "$label: more") }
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
private const val CENTS_STEP = 2

private fun times(n: Int) = if (n == 1) "1 repeat" else "$n repeats"

private fun keyLabel(semitones: Int): String = when {
    semitones == 0 -> "Original"
    semitones > 0 -> "+$semitones"
    else -> "−${-semitones}"
}

private fun semitones(n: Int) = "${keyLabel(n)} ${if (n == 1 || n == -1) "semitone" else "semitones"}"

private fun centsLabel(cents: Int) = if (cents == 0) "None" else "${keyLabel(cents)} cents"

private fun formatTenths(ms: Long): String =
    String.format(Locale.ROOT, "%d:%02d.%d", ms / 60_000, ms / 1000 % 60, ms / 100 % 10)
