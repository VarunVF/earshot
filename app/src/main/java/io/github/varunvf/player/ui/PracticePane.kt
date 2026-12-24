package io.github.varunvf.player.ui

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.data.Practice
import io.github.varunvf.player.data.Section
import io.github.varunvf.player.data.SettingsStore
import io.github.varunvf.player.data.SongShape
import io.github.varunvf.player.data.TempoAndKey
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.playback.PracticeController
import io.github.varunvf.player.playback.PracticeController.Companion.endingAt
import io.github.varunvf.player.playback.PracticeController.Companion.startingAt
import io.github.varunvf.player.playback.PracticeState
import io.github.varunvf.player.playback.TapTempo
import io.github.varunvf.player.playback.TempoFrom
import kotlin.math.roundToInt

/** Speed, key and a repeating part, for working on a song. */
@Composable
fun PracticePane(vm: MainViewModel, track: Track, onOpenScore: () -> Unit = {}, onOpenTuner: () -> Unit = {}, position: () -> Long) {
    val state by vm.practice.state.collectAsStateWithLifecycle()
    val active = state
    val sections by remember(track.id) { vm.sectionsFor(track.id) }.collectAsStateWithLifecycle(emptyList())
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // On a small or sideways screen there'd be no room left for the settings.
        val pinned = maxHeight >= ROOM_TO_PIN * LocalDensity.current.fontScale
        LazyColumn(Modifier.fillMaxSize()) {
            item { SongRow(vm, track, active != null) }
            item { SongTuningRow(vm, track, onOpenTuner) }
            if (active == null) {
                item { StartPractising(vm, track, sections) }
            } else {
                val loop = @Composable { LoopTools(vm, track, active, sections, position) }
                if (pinned) stickyHeader { loop() } else item { loop() }
                item {
                    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                        QuietButton("Score", onOpenScore, Modifier.fillMaxWidth().padding(top = 8.dp), EarshotIcons.Score)
                        PracticeSettings(vm, track, active, sections, position)
                    }
                }
            }
        }
    }
}

/** The song's tuning and capo, to get ready before playing it. */
@Composable
private fun SongTuningRow(vm: MainViewModel, track: Track, onTune: () -> Unit) {
    val tuning by remember(track.id) { vm.tuningFor(track.id) }.collectAsStateWithLifecycle(null)
    var editing by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        SongTuningButton(tuning, Modifier.weight(1f)) { editing = true }
        Tap("Tune", onTune)
    }
    if (editing) SongTuningDialog(vm, track, tuning) { editing = false }
}

@Composable
private fun SongRow(vm: MainViewModel, track: Track, on: Boolean) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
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
        if (on) Tap("Stop practising", vm.practice::stop)
    }
}

/** What practice mode does, or how this song was left last time. */
@Composable
private fun StartPractising(vm: MainViewModel, track: Track, sections: List<Section>) {
    val last by produceState<Practice?>(null, track.id) { value = vm.lastPractice(track.id) }
    val setUp = last?.let { describe(it, sections) }.orEmpty()
    Column(Modifier.padding(horizontal = 16.dp)) {
        Text(
            if (setUp.isEmpty()) "Repeats this song or a part of it, at your speed and key. The next song plays normally."
            else "Last time: ${setUp.joinToString(", ")}.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 16.dp),
        )
        if (setUp.isEmpty()) {
            MainButton("Start practising", { vm.practice.start() }, Modifier.fillMaxWidth())
        } else {
            MainButton("Carry on practising", { vm.practice.start() }, Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            QuietButton("Start from scratch", { vm.practice.start(fresh = true) }, Modifier.fillMaxWidth())
        }
    }
}

/** What's different from just playing the song, for deciding whether to carry on with it. */
private fun describe(practice: Practice, sections: List<Section>): List<String> = buildList {
    val parts = practice.playing(Long.MAX_VALUE)
    if (parts.isNotEmpty()) {
        val end = practice.loopEndMs?.let(::formatPosition) ?: "the end"
        add("looping " + (namesOf(parts, sections) ?: "${formatPosition(practice.loopStartMs ?: 0)} to $end"))
    }
    val speed = practice.speedAfter(practice.repeatsDone)
    if (practice.trainer) add("speed trainer at $speed%") else if (speed != 100) add("$speed% speed")
    if (practice.semitones != 0) add(semitones(practice.semitones))
    if (practice.cents != 0) add(centsLabel(practice.cents))
    if (practice.countInBeats > 0) add("count-in on")
    if (practice.gapMs > 0) add("${practice.gapMs / 1000} s gap")
}

/** The song's shape, and where the loop starts and ends. These stay on screen while the rest scrolls. */
@Composable
private fun LoopTools(vm: MainViewModel, track: Track, state: PracticeState, sections: List<Section>, position: () -> Long) {
    val practice = state.practice
    val change = vm.practice::change
    val player by vm.player.state.collectAsStateWithLifecycle()
    val shape by produceState<SongShape?>(null, track.uri, track.sizeBytes) {
        value = null // Rather than the last song's.
        vm.songShape(track).collect { value = it }
    }
    val parts = practice.playing(track.durationMs)

    Column(Modifier.background(MaterialTheme.colorScheme.background).padding(horizontal = 16.dp)) {
        Box(contentAlignment = Alignment.Center) {
            Waveform(
                shape = shape,
                durationMs = track.durationMs,
                position = position,
                parts = parts,
                sections = sections,
                current = playingSection(sections, parts, position),
                onSeek = vm.player::seekTo,
                onMoveStart = { at -> change { it.startingAt(at) } },
                onMoveEnd = { at -> change { it.endingAt(at, track.durationMs) } },
                modifier = Modifier.padding(top = 6.dp, bottom = 4.dp),
            )
            state.countIn?.let { CountInNumber(it) }
        }
        BeatLight(state, player.isPlaying, vm::exactPosition)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    loopLabel(state, sections),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Hint(if (state.beats.isEmpty()) repeatLabel(state) else "${repeatLabel(state)} · ${practice.bpm} bpm")
            }
            TextButton(onClick = vm.practice::again) { Text("Again") }
            if (practice.loopStartMs != null || practice.loopEndMs != null) {
                TextButton(onClick = { change { it.withParts(emptyList()) } }) { Text("Clear") }
            }
        }
        val start = practice.loopStartMs
        val end = practice.loopEndMs
        val latestStart = ((end ?: track.durationMs) - PracticeController.SHORTEST_LOOP_MS).coerceAtLeast(0)
        val earliestEnd = (start ?: 0) + PracticeController.SHORTEST_LOOP_MS
        val edges = listOf<@Composable (Modifier) -> Unit>(
            { modifier ->
                LoopEdge(
                    label = "Start",
                    button = "Start here (A)",
                    valueMs = start ?: 0,
                    isSet = start != null,
                    range = 0..latestStart,
                    onHere = {
                        val at = position()
                        // Starting after the old end means a new loop, so the end has to be set again.
                        change { it.copy(loopStartMs = at) }
                    },
                    onStep = { by -> change { it.startingAt((it.loopStartMs ?: 0) + by * NUDGE_MS) } },
                    onSet = { at -> change { it.startingAt(at) } },
                    modifier = modifier,
                )
            },
            { modifier ->
                LoopEdge(
                    label = "End",
                    button = "End here (B)",
                    valueMs = end ?: track.durationMs,
                    isSet = end != null,
                    range = earliestEnd..maxOf(earliestEnd, track.durationMs),
                    onHere = {
                        val at = position()
                        if (at < earliestEnd) vm.message = "The end has to come after the start"
                        else change { it.copy(loopEndMs = at) }
                    },
                    onStep = { by -> change { it.endingAt((it.loopEndMs ?: track.durationMs) + by * NUDGE_MS, track.durationMs) } },
                    onSet = { at -> change { it.endingAt(at, track.durationMs) } },
                    modifier = modifier,
                )
            },
        )
        if (LocalDensity.current.fontScale > 1.3f) {
            for (edge in edges) edge(Modifier.fillMaxWidth().padding(bottom = 8.dp))
        } else {
            Row(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (edge in edges) edge(Modifier.weight(1f))
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

/** One end of the loop: put it where the song is now, nudge it, or type it. */
@Composable
private fun LoopEdge(
    label: String,
    button: String,
    valueMs: Long,
    isSet: Boolean,
    range: LongRange,
    onHere: () -> Unit,
    onStep: (direction: Int) -> Unit,
    onSet: (Long) -> Unit,
    modifier: Modifier,
) {
    var typing by rememberSaveable { mutableStateOf(false) }
    Column(modifier.background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(18.dp)).padding(4.dp)) {
        FilledTonalButton(
            onClick = onHere,
            shape = RoundedCornerShape(14.dp),
            contentPadding = PaddingValues(horizontal = 8.dp),
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ),
            modifier = Modifier.fillMaxWidth(),
        ) { Text(button, maxLines = 1) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            StepButton(label, more = false, enabled = valueMs > range.first, Modifier.width(44.dp)) { onStep(-1) }
            TypedValue(label, formatTenths(valueMs), Modifier.weight(1f), quiet = !isSet) { typing = true }
            StepButton(label, more = true, enabled = valueMs < range.last, Modifier.width(44.dp)) { onStep(1) }
        }
    }
    if (typing) TimeDialog(label, valueMs, range, onSet) { typing = false }
}

/** The section the song is in now. It only changes when the song moves into another one. */
@Composable
private fun playingSection(sections: List<Section>, parts: List<LongRange>, position: () -> Long): Section? {
    val at by rememberUpdatedState(position)
    val current by remember(sections, parts) { derivedStateOf { sectionAt(at(), sections, parts) } }
    return current
}

/**
 * The section at [positionMs]. Where sections overlap, it's one that's being looped, or else the one that started
 * last. A moment past the end of a part still counts as that part, because the player takes a moment to jump back.
 */
fun sectionAt(positionMs: Long, sections: List<Section>, parts: List<LongRange>): Section? {
    val justEnded = parts.firstOrNull { positionMs in it.last..it.last + JUMP_BACK_MS }
    val at = if (justEnded == null || parts.any { positionMs in it.first until it.last }) positionMs else justEnded.last - 1
    val here = sections.filter { at in it.startMs until it.endMs }
    return here.lastOrNull { it.range in parts } ?: here.maxByOrNull { it.startMs }
}

@Composable
private fun PracticeSettings(vm: MainViewModel, track: Track, state: PracticeState, sections: List<Section>, position: () -> Long) {
    val practice = state.practice
    val change = vm.practice::change
    val tags by produceState(TempoAndKey(), track.uri, track.sizeBytes) { value = vm.tempoAndKey(track) }
    val closed by vm.closedPracticeGroups.collectAsStateWithLifecycle()

    @Composable
    fun Group(name: String, summary: String, content: @Composable () -> Unit) =
        PracticeGroup(name, summary, name !in closed, { vm.setPracticeGroupClosed(name, !it) }, content)

    Group("Sections", if (sections.isEmpty()) "None yet" else "${sections.size}") {
        SectionTools(vm, track, practice, sections, position)
    }
    Group("Speed", if (practice.trainer) "${state.speed}%, up to ${practice.trainerTarget}%" else "${practice.speed}%") {
        Panel {
            PracticeStepper("Speed", { it.speed }, { copy(speed = it) }, practice, change, PracticeController.SPEEDS, "${practice.speed}%", "%", by = 5)
            SpeedTrainer(state, change, vm.practice::restartTrainer)
        }
    }
    Group("Key", listOfNotNull(keyLabel(practice.semitones), centsLabel(practice.cents).takeIf { practice.cents != 0 }).joinToString(", ")) {
        Panel { KeyTools(vm, practice, tags, change) }
    }
    val tempo = when (state.tempoFrom) {
        TempoFrom.StillListening -> "Listening…"
        TempoFrom.Nowhere -> "Not set"
        else -> "${practice.bpm} bpm"
    }
    Group("Tempo", tempo) {
        Panel { TempoTools(state, tags, change) { vm.exactPosition().takeIf { vm.player.state.value.isPlaying } } }
    }
    val before = listOfNotNull(
        "${practice.gapMs / 1000} s gap".takeIf { practice.gapMs > 0 },
        clicks(practice.countInBeats).takeIf { practice.countInBeats > 0 },
    )
    Group("Before each repeat", before.joinToString(", ").ifEmpty { "Nothing" }) {
        Panel { BeforeEachRepeat(practice, change) }
    }
}

/** Some settings under a heading that opens and closes them. When closed, [summary] says how they're set. */
@Composable
private fun PracticeGroup(name: String, summary: String, open: Boolean, onOpen: (Boolean) -> Unit, content: @Composable () -> Unit) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClickLabel = if (open) "Close" else "Open", role = Role.Button) { onOpen(!open) }
            .semantics(mergeDescendants = true) {
                heading()
                stateDescription = if (open) "Open" else "Closed"
            }
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(name, style = MaterialTheme.typography.titleSmall, color = quiet)
        Text(
            if (open) "" else summary,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(EarshotIcons.Down, contentDescription = null, tint = quiet, modifier = Modifier.rotate(if (open) 180f else 0f))
    }
    AnimatedVisibility(open) { Column(Modifier.padding(bottom = 6.dp)) { content() } }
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

/** The sections being looped, or null if part of the loop isn't one. */
private fun namesOf(parts: List<LongRange>, sections: List<Section>): String? {
    val names = parts.map { part -> sections.firstOrNull { it.range == part }?.name ?: return null }
    return names.joinToString(" + ")
}

private fun loopLabel(state: PracticeState, sections: List<Section>): String {
    if (state.countIn != null) return "Counting in"
    if (state.countingIn) return "Gap before the next repeat"
    val parts = state.practice.playing(Long.MAX_VALUE)
    if (parts.isEmpty()) return "Repeating the whole song"
    return "Looping " + (namesOf(parts, sections) ?: "your part")
}

private fun repeatLabel(state: PracticeState): String {
    val practice = state.practice
    val climbing = practice.trainer && state.speed < practice.trainerTarget
    return if (climbing) "Repeat ${state.repeatsDone % practice.trainerRepeats + 1} of ${practice.trainerRepeats}" else "Repeat ${state.repeatsDone + 1}"
}

/** Marks, names and picks parts of the song. */
@Composable
private fun SectionTools(vm: MainViewModel, track: Track, practice: Practice, sections: List<Section>, position: () -> Long) {
    var naming by remember { mutableStateOf<Section?>(null) }
    // The section picked last, so that moving the loop's edges can move it too.
    var picked by rememberSaveable { mutableStateOf<Long?>(null) }
    var marking by rememberSaveable { mutableStateOf<Long?>(null) }
    val change = vm.practice::change
    val playing = practice.playing(track.durationMs)
    val current = playingSection(sections, playing, position)

    val loop = playing.singleOrNull()
    if (loop != null && sections.none { it.range == loop }) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Tap("Save the loop as a section", { naming = Section(0, track.id, "", loop.first, loop.last) }, strong = true)
            sections.firstOrNull { it.id == picked }?.let { section ->
                TextButton(onClick = { vm.saveSection(section.copy(startMs = loop.first, endMs = loop.last)) }) { Text("Move ${section.name} here") }
            }
        }
    }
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
        val isCurrent = section.id == current?.id
        val shape = RoundedCornerShape(16.dp)
        ListItem(
            modifier = Modifier
                .padding(top = 4.dp)
                .clip(shape)
                .then(if (isCurrent) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)
                .semantics { if (isCurrent) stateDescription = "Playing" },
            colors = ListItemDefaults.colors(
                containerColor = if (isCurrent) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent,
            ),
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
                color = when {
                    isCurrent -> MaterialTheme.colorScheme.primary
                    on -> MaterialTheme.colorScheme.secondary
                    else -> MaterialTheme.colorScheme.onSurface
                },
            )
        }
    }
    naming?.let { SectionNameDialog(it, onSave = vm::saveSection, onDismiss = { naming = null }) }
}

private fun newSectionName(sections: List<Section>): String =
    generateSequence(sections.size + 1) { it + 1 }.map { "Section $it" }.first { name -> sections.none { it.name == name } }

/** Steps through one of the numbers in a [Practice]. */
@Composable
private fun PracticeStepper(
    label: String,
    get: (Practice) -> Int,
    set: Practice.(Int) -> Practice,
    practice: Practice,
    change: ((Practice) -> Practice) -> Unit,
    range: IntRange,
    shown: String,
    unit: String = "",
    by: Int = 1,
) = Stepper(
    label,
    get(practice),
    range,
    // Starts from the number as it is when it changes, so that quick taps all count.
    onStep = { direction -> change { it.set((get(it) + direction * by).coerceIn(range)) } },
    onSet = { number -> change { it.set(number) } },
    shown,
    unit,
)

@Composable
private fun SpeedTrainer(state: PracticeState, change: ((Practice) -> Practice) -> Unit, onRestart: () -> Unit) {
    val practice = state.practice
    ToggleRow("Speed trainer", practice.trainer) { on -> change { it.copy(trainer = on) } }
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
        when {
            climb <= 0 -> "This is as fast as it goes. Lower the speed to leave room to climb"
            state.speed == practice.speed && practice.speed >= 100 ->
                "Climbs from ${practice.speed}% to ${practice.trainerTarget}%. Lower the speed above to start slower"
            else -> "Now ${state.speed}%. Tap Again if a repeat went wrong, and it won't count"
        },
        Modifier.padding(top = 4.dp),
    )
    if (state.speed > practice.speed) {
        TextButton(onClick = onRestart) { Text("Go back to ${practice.speed}%") }
    }
    val targets = minOf(practice.speed + 1, PracticeController.SPEEDS.last)..PracticeController.SPEEDS.last
    PracticeStepper("Up to", { it.trainerTarget }, { copy(trainerTarget = it) }, practice, change, targets, "${practice.trainerTarget}%", "%", by = 5)
    PracticeStepper(
        "Faster by", { it.trainerStep }, { copy(trainerStep = it) }, practice, change,
        PracticeController.TRAINER_STEPS, "${practice.trainerStep}%", "%",
    )
    PracticeStepper(
        "After every", { it.trainerRepeats }, { copy(trainerRepeats = it) }, practice, change,
        PracticeController.TRAINER_REPEATS, times(practice.trainerRepeats), "repeats",
    )
}

@Composable
private fun KeyTools(vm: MainViewModel, practice: Practice, tags: TempoAndKey, change: ((Practice) -> Practice) -> Unit) {
    PracticeStepper(
        "Key", { it.semitones }, { copy(semitones = it) }, practice, change,
        PracticeController.SEMITONES, keyLabel(practice.semitones), "semitones",
    )
    tags.key?.let { key ->
        Hint(
            if (practice.semitones == 0) "The song is in $key" else "${semitones(practice.semitones)}, sounds in ${key.shifted(practice.semitones)}",
        )
    }
    PracticeStepper(
        "Fine tuning", { it.cents }, { copy(cents = it) }, practice, change,
        PracticeController.CENTS, centsLabel(practice.cents), "cents", by = CENTS_STEP,
    )

    val playing by vm.referenceTone.playing.collectAsStateWithLifecycle()
    val hz by vm.tuningHz.collectAsStateWithLifecycle()
    DisposableEffect(Unit) { onDispose { vm.referenceTone.stop() } }
    Stepper("Tuning note", hz, SettingsStore.TUNINGS, { vm.setTuningHz(hz + it) }, vm::setTuningHz, "A = $hz Hz", "Hz")
    Tap(
        if (playing) "Stop the note" else "Play the note",
        { if (playing) vm.referenceTone.stop() else vm.referenceTone.start(hz) },
        strong = playing,
    )
}

/** The song's tempo, which times the count-in and the light that shows the beat. */
@Composable
private fun TempoTools(
    state: PracticeState,
    tags: TempoAndKey,
    change: ((Practice) -> Practice) -> Unit,
    /** Where the song is, or null when it isn't playing. */
    playingAt: () -> Long?,
) {
    val practice = state.practice
    val bpm = practice.bpm
    val taps = remember { TapTempo() }
    PracticeStepper("Song's tempo", { it.bpm }, { copy(bpm = it) }, practice, change, PracticeController.TEMPOS, "$bpm bpm", "bpm")
    val source = when (state.tempoFrom) {
        TempoFrom.StillListening -> "Listening to the song for its tempo…"
        TempoFrom.Song -> "Not in the song's file, so this is a guess from the sound. Halve or double it if that feels right"
        TempoFrom.File -> "From the song's file"
        TempoFrom.User -> "Set by you"
        TempoFrom.Nowhere -> "Earshot couldn't hear a steady beat. Tap along to set one"
    }
    Hint(if (state.speed == 100) source else "$source. At ${state.speed}% speed that's ${(bpm * state.speed / 100f).roundToInt()} bpm")
    Hint("If the light is off the beat, tap along while the song plays to line it up", Modifier.padding(top = 4.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Tap("Tap the beat", {
            taps.tap(SystemClock.elapsedRealtime())?.let { tapped ->
                // Tapping along to slowed-down music gives the slower tempo.
                val beatAt = playingAt()?.let { at -> (at - tapped.sinceBeatMs * state.speed / 100).coerceAtLeast(0) }
                change { it.copy(bpm = tapped.bpm * 100 / state.speed, beatAtMs = beatAt ?: it.beatAtMs) }
            }
        })
        if (bpm / 2 >= PracticeController.TEMPOS.first) Tap("Halve", { change { it.copy(bpm = (it.bpm / 2f).roundToInt()) } })
        if (bpm * 2 <= PracticeController.TEMPOS.last) Tap("Double", { change { it.copy(bpm = it.bpm * 2) } })
        tags.bpm?.takeIf { it != bpm }?.let { tagged ->
            TextButton(onClick = { change { it.copy(bpm = tagged) } }) { Text("Use $tagged from the file") }
        }
        state.heardBpm?.takeIf { it != bpm && it != tags.bpm }?.let { heard ->
            TextButton(onClick = { change { it.copy(bpm = heard) } }) { Text("Use $heard, as heard") }
        }
    }
}

@Composable
private fun BeforeEachRepeat(practice: Practice, change: ((Practice) -> Practice) -> Unit) {
    PracticeStepper(
        "Gap", { it.gapMs / 1000 }, { copy(gapMs = it * 1000) }, practice, change,
        0..PracticeController.LONGEST_GAP_MS / 1000, if (practice.gapMs == 0) "None" else "${practice.gapMs / 1000} s", "seconds",
    )
    ToggleRow("Count-in", practice.countInBeats > 0) { on -> change { it.copy(countInBeats = if (on) 4 else 0) } }
    if (practice.countInBeats == 0) return
    PracticeStepper("Clicks", { it.countInBeats }, { copy(countInBeats = it) }, practice, change, CLICKS, "${practice.countInBeats}")
}

@Composable
private fun ToggleRow(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        EarshotSwitch(on, onChange)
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
private const val JUMP_BACK_MS = 400L
private val CLICKS = 1..16

/** The least height that leaves room to scroll the settings under the waveform. */
private val ROOM_TO_PIN = 400.dp

private fun clicks(n: Int) = if (n == 1) "1 click" else "$n clicks"

private fun times(n: Int) = if (n == 1) "1 repeat" else "$n repeats"

private fun keyLabel(semitones: Int): String = when {
    semitones == 0 -> "Original"
    semitones > 0 -> "+$semitones"
    else -> "−${-semitones}"
}

private fun semitones(n: Int) = "${keyLabel(n)} ${if (n == 1 || n == -1) "semitone" else "semitones"}"

private fun centsLabel(cents: Int) = if (cents == 0) "None" else "${keyLabel(cents)} cents"
