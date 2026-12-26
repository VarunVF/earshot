package io.github.varunvf.player.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.varunvf.player.chords.Chord
import io.github.varunvf.player.chords.ChordChange
import io.github.varunvf.player.chords.ChordShape
import io.github.varunvf.player.chords.ChordShapes
import io.github.varunvf.player.chords.ChordSheet
import io.github.varunvf.player.data.SettingsStore
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.data.isSung
import io.github.varunvf.player.tuner.Tuning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** What the chord sheet can open. */
class ChordsActions(val onType: () -> Unit, val onEditText: () -> Unit, val onMove: () -> Unit, val onTune: (Track) -> Unit = {})

/**
 * A chord sheet that follows the song, with the shapes of the chord to play now and the next two. Practice mode is on
 * meanwhile, set up as the song was last left.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChordsScreen(vm: MainViewModel, trackId: Long, actions: ChordsActions, onBack: () -> Unit, chords: ChordsViewModel = viewModel()) {
    val practised = rememberPractisedSong(vm, trackId, onBack)
    val song = practised.song ?: return
    val found by remember(trackId) { chords.of(trackId) }.collectAsStateWithLifecycle(null)
    val tuning by remember(trackId) { vm.tuningFor(trackId) }.collectAsStateWithLifecycle(null)
    /** Null when the lines aren't being timed, or else whether to start tapping along. */
    var timing by rememberSaveable { mutableStateOf<Boolean?>(null) }
    timing?.let { tapAlong ->
        BackHandler { timing = null }
        TimeChords(vm, chords, song, tapAlong) { timing = null }
        return
    }
    var removing by rememberSaveable { mutableStateOf(false) }
    if (removing) ConfirmDialog("Remove this chord sheet?", "Its chords and their times will be lost.", "Remove", { chords.remove(trackId) }) { removing = false }

    val saved = found?.saved
    val sheet = found?.sheet
    val hides = saved?.hidesShapes == true
    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(song.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        tuning?.takeIf { !it.isEmpty }?.let {
                            Text("$it", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                },
                navigationIcon = { BackButton(practised.leave) },
                actions = {
                    TunerButton(vm, song, actions.onTune)
                    if (sheet != null) {
                        OverflowMenu(
                            listOf(
                                "Change the timing" to { timing = false },
                                "Move or change chords" to actions.onMove,
                                "Edit as text" to actions.onEditText,
                                "Paste a new one" to actions.onType,
                                "Remove this chord sheet" to { removing = true },
                            ),
                        )
                    }
                },
            )
        },
        snackbarHost = { MessageHost(vm) },
        bottomBar = {
            if (sheet != null) {
                PractiseControls(vm, {}, moves = true) { practice ->
                    if (practice.loopStartMs != null || practice.loopEndMs != null) {
                        IconButton(onClick = { vm.practice.change { it.withParts(emptyList()) } }) {
                            Icon(EarshotIcons.Repeat, contentDescription = "Stop looping", tint = MaterialTheme.colorScheme.secondary)
                        }
                    }
                    SizeButton(chords)
                    TextButton(onClick = { chords.hideShapes(trackId, !hides) }) { Text(if (hides) "Show shapes" else "Hide shapes", maxLines = 1) }
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when {
                found == null -> Unit
                sheet == null || saved == null -> NoChords(actions.onType)
                else -> {
                    val shapes = rememberShapes(sheet.names, tuning?.tuning, saved.shapes) { saved.pickedShapes }
                    var changing by rememberSaveable { mutableStateOf<String?>(null) }
                    changing?.let { name ->
                        ShapesDialog(name, shapes.choices(name), shapes.of(name), { chords.pickShape(trackId, name, it) }) { changing = null }
                    }
                    Playing(vm, chords, sheet, song.durationMs, shapes.takeUnless { hides }, onShape = { if (shapes.choices(it).size > 1) changing = it }) { timing = true }
                }
            }
        }
    }
}

@Composable
private fun NoChords(onType: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("See each chord as the song gets to it", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(
            "Paste lyrics with the chords above them, then play the song and tap along to time it. Earshot shows how to play each chord.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        MainButton("Paste a chord sheet", onType)
    }
}

/** Ways to play each chord of a sheet. [all] has the usual one first, and is null while they're being worked out. */
private class SheetShapes(private val all: Map<String, List<ChordShape>>?, private val picked: Map<String, ChordShape>) {
    val ready: Boolean get() = all != null

    fun choices(name: String): List<ChordShape> = all?.get(name).orEmpty()

    /** A shape that was picked for another tuning doesn't make the same chord in this one, so it isn't used. */
    fun of(name: String): ChordShape? = choices(name).let { all -> picked[name]?.takeIf { it in all } ?: all.firstOrNull() }
}

@Composable
private fun rememberShapes(names: List<String>, tuning: Tuning?, saved: String, readPicked: () -> Map<String, ChordShape>): SheetShapes {
    val all by produceState<Map<String, List<ChordShape>>?>(null, names, tuning) {
        value = withContext(Dispatchers.Default) { ChordShapes(tuning).let { finder -> names.associateWith(finder::of) } }
    }
    val picked = remember(saved) { readPicked() }
    return SheetShapes(all, picked)
}

@Composable
private fun SizeButton(chords: ChordsViewModel) {
    val size by chords.size.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }, Modifier.semantics { contentDescription = "Text size" }) { Text("Aa", maxLines = 1) }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            SettingsStore.CHORDS_SIZES.zip(listOf("Small", "Medium", "Large", "Very large")).forEach { (choice, name) ->
                DropdownMenuItem(text = { Text(name) }, leadingIcon = { RadioButton(choice == size, onClick = null) }, onClick = { open = false; chords.setSize(choice) })
            }
        }
    }
}

/** The chords to play, and the sheet below or beside them. [shapes] is null while the shapes are hidden. */
@Composable
private fun Playing(
    vm: MainViewModel,
    chords: ChordsViewModel,
    sheet: ChordSheet,
    songMs: Long,
    shapes: SheetShapes?,
    onShape: (String) -> Unit,
    onTime: () -> Unit,
) {
    val changes = remember(sheet, songMs) { sheet.changes(songMs) }
    val lyrics = remember(sheet) { sheet.lyrics }
    var position by remember { mutableLongStateOf(vm.exactPosition()) }
    val lifecycle = shownLifecycle()
    LaunchedEffect(Unit) {
        while (true) {
            lifecycle.awaitShown()
            position = vm.exactPosition()
            delay(LOOK_EVERY_MS)
        }
    }
    val now by remember(changes) { derivedStateOf { changes.indexOfLast { it.timeMs <= position } } }
    val line by remember(lyrics) { derivedStateOf { lyrics.lineAt(position) } }
    val size by chords.size.collectAsStateWithLifecycle()
    val cards = @Composable { modifier: Modifier ->
        if (changes.isNotEmpty()) NextChords(changes, now, shapes, onShape, modifier)
        else if (sheet.names.isNotEmpty() && shapes != null) AllChords(sheet.names, shapes, onShape, modifier)
    }
    val lines = @Composable { modifier: Modifier ->
        Column(modifier) {
            val untimed = lyrics.lines.count { it.isSung && it.timeMs == null }
            if (untimed > 0) {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (!sheet.synced) "Tap along once, and it follows the song." else if (untimed == 1) "1 line has no time yet." else "$untimed lines have no time yet.",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = onTime) { Text(if (sheet.synced) "Time them" else "Sync with song") }
                }
            }
            SheetLines(sheet, line, changes.getOrNull(now), size) { vm.player.seekTo(it) }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Side by side when there isn't room for both on top of each other, as in landscape.
        if (maxHeight < 420.dp && maxWidth >= 560.dp) {
            Row(Modifier.fillMaxSize()) {
                if (changes.isNotEmpty() || shapes != null) cards(Modifier.weight(0.8f).verticalScroll(rememberScrollState()))
                lines(Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                cards(Modifier.widthIn(max = 560.dp))
                lines(Modifier.weight(1f).widthIn(max = 720.dp).fillMaxWidth())
            }
        }
    }
}

/** The chord to play now, and the two after it, so that the fingers can get ready. The same chord again doesn't count. */
@Composable
private fun NextChords(changes: List<ChordChange>, now: Int, shapes: SheetShapes?, onShape: (String) -> Unit, modifier: Modifier) {
    val playing = changes.getOrNull(now)?.name
    val next = ArrayList<String>()
    var last = playing
    for (change in changes.drop(now + 1)) {
        if (change.name == last) continue
        last = change.name
        next += change.name
        if (next.size == 2) break
    }
    Row(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(10.dp), Alignment.Bottom) {
        ChordCard("Now", playing, shapes, onShape, Modifier.weight(1.3f), isNow = true)
        ChordCard("Next", next.getOrNull(0), shapes, onShape, Modifier.weight(1f))
        ChordCard("Then", next.getOrNull(1), shapes, onShape, Modifier.weight(1f))
    }
}

/** Every chord in the sheet, for when it doesn't follow the song yet. */
@Composable
private fun AllChords(names: List<String>, shapes: SheetShapes, onShape: (String) -> Unit, modifier: Modifier) {
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for (name in names) ChordCard(null, name, shapes, onShape, Modifier.width(92.dp))
    }
}

/** A chord with its shape, if there's one to show. */
@Composable
private fun ChordCard(label: String?, name: String?, shapes: SheetShapes?, onShape: (String) -> Unit, modifier: Modifier, isNow: Boolean = false) {
    val colours = MaterialTheme.colorScheme
    val corners = RoundedCornerShape(18.dp)
    val shape = if (name == null || shapes == null) null else shapes.of(name)
    Column(
        modifier
            .clip(corners)
            .background(if (isNow) colours.surfaceContainerHigh else colours.surfaceContainer)
            .border(1.5.dp, if (isNow) colours.primary else Color.Transparent, corners)
            .then(if (name != null && shape != null) Modifier.clickable(onClickLabel = "Pick another shape") { onShape(name) } else Modifier)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (label != null) Text(label, style = MaterialTheme.typography.labelMedium, color = if (isNow) colours.primary else colours.onSurfaceVariant, maxLines = 1)
        Text(
            name?.let(Chord::pretty) ?: "–",
            style = MaterialTheme.typography.titleMedium.copy(fontSize = if (isNow) 26.sp else 19.sp, lineHeight = if (isNow) 32.sp else 25.sp),
            fontWeight = FontWeight.Bold,
            color = if (name == null) colours.outline else colours.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (shapes == null) return@Column
        Spacer(Modifier.height(4.dp))
        // As tall without a shape, so that the words below don't jump.
        Box(Modifier.fillMaxWidth().height(if (isNow) 104.dp else 78.dp), contentAlignment = Alignment.Center) {
            if (shape != null) ShapeDiagram(shape, Modifier.fillMaxHeight(), if (isNow) colours.primary else colours.onSurface)
            else if (shapes.ready && name != null && Chord.pretty(name) != Chord.NONE) {
                Text("No shape", style = MaterialTheme.typography.labelMedium, color = colours.outline, textAlign = TextAlign.Center)
            }
        }
    }
}

/** The words with their chords. Tapping a line goes there. */
@Composable
private fun SheetLines(sheet: ChordSheet, current: Int, now: ChordChange?, size: Int, onSeek: (Long) -> Unit) {
    val list = rememberLazyListState()
    LaunchedEffect(sheet, current) {
        // Leaves the list alone while the user is scrolling through it.
        if (current >= 0 && !list.isScrollInProgress) list.animateScrollToItem(current, scrollOffset = -list.layoutInfo.viewportSize.height / 4)
    }
    val colours = MaterialTheme.colorScheme
    LazyColumn(Modifier.fillMaxSize().semantics { contentDescription = "Chord sheet" }, list, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp)) {
        itemsIndexed(sheet.lines) { index, line ->
            val time = line.timeMs
            val isHeading = line.chords.isEmpty() && line.text.startsWith('[')
            ChordWords(
                line,
                if (isHeading) size * 3 / 4 else size,
                when {
                    index == current -> colours.primary
                    sheet.synced || isHeading -> colours.onSurfaceVariant
                    else -> colours.onSurface
                },
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .then(if (time != null) Modifier.clickable { onSeek(time) } else Modifier)
                    .semantics(mergeDescendants = true) { if (index == current) selected = true }
                    .padding(vertical = if (line.words.isEmpty() && line.chords.isEmpty()) 2.dp else 6.dp),
            ) { chord ->
                ChordName(line.chords[chord].name, size, now = now != null && now.line == index && now.chord == chord)
            }
        }
    }
}

/** Other ways to play a chord. The one that's picked is kept for this song. */
@Composable
private fun ShapesDialog(name: String, shapes: List<ChordShape>, picked: ChordShape?, onPick: (ChordShape?) -> Unit, onDismiss: () -> Unit) {
    val colours = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Shapes for ${Chord.pretty(name)}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Earshot remembers the one you pick for this song.", style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    shapes.forEachIndexed { i, shape ->
                        val on = shape == picked
                        val corners = RoundedCornerShape(14.dp)
                        Box(
                            Modifier
                                .clip(corners)
                                .background(colours.surfaceContainer)
                                .border(1.5.dp, if (on) colours.primary else Color.Transparent, corners)
                                // The first is what Earshot shows by itself, so there's nothing to remember.
                                .clickable { onPick(shape.takeIf { i > 0 }); onDismiss() }
                                .semantics { selected = on }
                                .padding(6.dp),
                        ) { ShapeDiagram(shape, Modifier.height(88.dp), if (on) colours.primary else colours.onSurface) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

private const val LOOK_EVERY_MS = 50L
