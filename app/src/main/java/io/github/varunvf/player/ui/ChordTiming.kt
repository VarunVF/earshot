package io.github.varunvf.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.varunvf.player.chords.Chord
import io.github.varunvf.player.chords.ChordChange
import io.github.varunvf.player.chords.ChordSheet
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.data.isSung
import io.github.varunvf.player.data.roomFor
import io.github.varunvf.player.data.shifted
import io.github.varunvf.player.data.withTime
import io.github.varunvf.player.data.withoutTimes

/** For timing a chord sheet: tapping as each line begins, and then nudging any chord that comes too soon or too late. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeChords(vm: MainViewModel, chords: ChordsViewModel, song: Track, tapAlong: Boolean, onDone: () -> Unit) {
    val timer = rememberLineTimer(vm, song.id, ChordSheet::lyrics) { chords.save(song.id, it) }
    LaunchedEffect(Unit) {
        val found = chords.sheetNow(song.id) ?: return@LaunchedEffect onDone()
        timer.open(found, tapAlong)
    }
    val sheet = timer.content ?: return
    val lines = timer.lines
    timer.FollowSong()
    val changes = remember(sheet, song.durationMs) { sheet.changes(song.durationMs) }
    val wide = LocalConfiguration.current.screenWidthDp >= WIDE_DP
    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(song.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { BackButton(onDone) },
                actions = {
                    if (sheet.synced) {
                        OverflowMenu(
                            listOf(
                                "All lines 0.1 s earlier" to { timer.change(sheet.withTimes(lines.shifted(-NUDGE_MS)), timer.picked) },
                                "All lines 0.1 s later" to { timer.change(sheet.withTimes(lines.shifted(NUDGE_MS)), timer.picked) },
                                "Clear all times" to { timer.startOver(sheet.withTimes(lines.withoutTimes(0))) },
                            ),
                        )
                    }
                },
            )
        },
        bottomBar = {
            PractiseControls(vm, {
                TapAlong(
                    vm, timer, wide, "Tap a line to change when it starts, or when its chords change.",
                    onTap = timer.tap { line, at -> sheet.withTimes(lines.withTime(line, at)) },
                    onDone = onDone,
                )
            }, moves = true) { StopLooping(vm, it) }
        },
    ) { pad ->
        val sung by remember(lines) { derivedStateOf { lines.lineAt(timer.position) } }
        val now by remember(changes) { derivedStateOf { changes.lastOrNull { it.timeMs <= timer.position } } }
        val list = rememberLazyListState()
        val shown = timer.picked ?: sung
        LaunchedEffect(shown) {
            if (shown >= 0 && !list.isScrollInProgress) list.animateScrollToItem(shown, scrollOffset = -list.layoutInfo.viewportSize.height / 3)
        }
        val colours = MaterialTheme.colorScheme
        Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(Modifier.widthIn(max = 720.dp).fillMaxSize(), list, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
                itemsIndexed(sheet.lines) { index, line ->
                    val isSung = lines.lines[index].isSung
                    val isPicked = index == timer.picked
                    val shape = RoundedCornerShape(12.dp)
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(if (isPicked) colours.surfaceContainerHigh else Color.Transparent)
                            .border(1.5.dp, if (isPicked) colours.secondary else Color.Transparent, shape)
                            .then(
                                if (isSung) Modifier.clickable(onClickLabel = if (isPicked && timer.chosen) "Let go of this line" else "Change this line") { timer.toggle(index) }
                                else Modifier,
                            )
                            .semantics(mergeDescendants = !(isPicked && timer.chosen)) {
                                if (isPicked) stateDescription = if (timer.chosen) "Picked" else "Next to tap" else if (index == sung) stateDescription = "Being sung"
                            }
                            .padding(horizontal = 10.dp, vertical = if (isSung) 8.dp else 4.dp),
                    ) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                line.timeMs?.let(::formatTenths) ?: if (!isSung) "" else if (sheet.synced) "No time" else "–",
                                Modifier.widthIn(min = 60.dp).padding(bottom = 4.dp),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (line.timeMs == null && sheet.synced) colours.secondary else colours.onSurfaceVariant,
                            )
                            ChordWords(line, TEXT_SIZE, if (index == sung) colours.primary else if (isPicked) colours.onSurface else colours.onSurfaceVariant, Modifier.weight(1f)) { chord ->
                                ChordName(line.chords[chord].name, TEXT_SIZE, now = now?.line == index && now?.chord == chord)
                            }
                        }
                        if (isPicked && timer.chosen) {
                            LineTimes(vm, timer, sheet, index, song.durationMs)
                            if (line.timeMs != null && line.chords.isNotEmpty()) ChordTimes(timer, sheet, index, changes.filter { it.line == index }, song.durationMs)
                        }
                    }
                }
            }
        }
    }
}

/** When the picked line starts. */
@Composable
private fun LineTimes(vm: MainViewModel, timer: LineTimer<ChordSheet>, sheet: ChordSheet, index: Int, durationMs: Long) {
    val lines = timer.lines
    val time = sheet.lines[index].timeMs
    val room = lines.roomFor(index).within(durationMs)
    fun set(at: Long) = timer.change(sheet.withTimes(lines.withTime(index, at.coerceIn(room))), index)
    fun clear(to: Int) = timer.change(sheet.withTimes(lines.withoutTimes(index, to)), index)
    var typing by rememberSaveable(index) { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (time != null) {
            StepButton("When this line starts", more = false, enabled = time > room.first) { set(time - NUDGE_MS) }
            TypedValue("This line starts at", formatTenths(time), Modifier.widthIn(min = 80.dp)) { typing = true }
            StepButton("When this line starts", more = true, enabled = time < room.last) { set(time + NUDGE_MS) }
        } else {
            Text("No time yet", Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val here = timer.position
            TextButton(onClick = { set(vm.exactPosition()) }, enabled = here in room) { Text("Set to now") }
        }
        Spacer(Modifier.weight(1f))
        val clear = listOfNotNull(
            if (time != null) "Clear this time" to { clear(index) } else null,
            if (sheet.lines.drop(index + 1).any { it.timeMs != null }) "Clear times from here on" to { clear(sheet.lines.lastIndex) } else null,
        )
        if (clear.isNotEmpty()) OverflowMenu(clear, description = "Options for this line's time")
    }
    if (typing && time != null) TimeDialog("This line starts at", time, room, ::set) { typing = false }
}

/** When each chord in the picked line comes. Earshot estimates that until the user says. */
@Composable
private fun ChordTimes(timer: LineTimer<ChordSheet>, sheet: ChordSheet, index: Int, changes: List<ChordChange>, durationMs: Long) {
    val line = sheet.lines[index]
    val start = line.timeMs ?: return
    var chosen by rememberSaveable(index) { mutableIntStateOf(-1) }
    val end = sheet.lines.drop(index + 1).firstNotNullOfOrNull { it.timeMs } ?: durationMs.coerceAtLeast(start)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        changes.forEachIndexed { i, change ->
            FilterChip(i == chosen, onClick = { chosen = if (i == chosen) -1 else i }, label = { Text("${Chord.pretty(change.name)}  ${formatTenths(change.timeMs)}") })
        }
    }
    val change = changes.getOrNull(chosen)
    if (change == null) {
        Text(
            "Chord times are estimated from the words. Tap one to change it.",
            Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    // Chords stay in order.
    val earliest = changes.getOrNull(chosen - 1)?.timeMs ?: start
    val latest = changes.getOrNull(chosen + 1)?.takeIf { line.chords[chosen + 1].afterMs != null }?.timeMs ?: end
    val room = earliest..maxOf(earliest, latest)
    fun set(at: Long?) = timer.change(sheet.withAfter(index, chosen, at?.let { it.coerceIn(room) - start }), index)
    val label = "When ${Chord.pretty(change.name)} comes"
    var typing by rememberSaveable(index, chosen) { mutableStateOf(false) }
    FlowRow(itemVerticalAlignment = Alignment.CenterVertically) {
        StepButton(label, more = false, enabled = change.timeMs > room.first) { set(change.timeMs - NUDGE_MS) }
        TypedValue(label, formatTenths(change.timeMs), Modifier.widthIn(min = 80.dp)) { typing = true }
        StepButton(label, more = true, enabled = change.timeMs < room.last) { set(change.timeMs + NUDGE_MS) }
        TextButton(onClick = { set(timer.position) }, enabled = timer.position in room) { Text("Now") }
        if (line.chords[chosen].afterMs != null) TextButton(onClick = { set(null) }) { Text("Estimate it") }
    }
    if (typing) TimeDialog(label, change.timeMs, room, ::set) { typing = false }
}

private const val TEXT_SIZE = 18
private const val NUDGE_MS = 100L
