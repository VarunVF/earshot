package io.github.varunvf.player.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.varunvf.player.chords.Chord
import io.github.varunvf.player.chords.ChordSheet
import io.github.varunvf.player.chords.ChordText
import kotlin.math.abs
import kotlinx.coroutines.launch

/** What to start with when a chord sheet is entered. */
enum class ChordsStart {
    /** An empty box. */
    New,

    /** The song's sheet as text. */
    Text,

    /** The song's sheet with chords that can be dragged. */
    Move,
}

/**
 * For pasting or typing a chord sheet, and then checking that each chord is above the right word. The song may end
 * meanwhile, so this is a screen of its own and not part of the one that follows the song.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EnterChordsScreen(vm: MainViewModel, trackId: Long, start: ChordsStart, onBack: () -> Unit, chords: ChordsViewModel = viewModel()) {
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    val song = tracks.firstOrNull { it.id == trackId } ?: return
    val replacing by remember(trackId) { chords.of(trackId) }.collectAsStateWithLifecycle(null)
    var text by rememberSaveable { mutableStateOf("") }
    /** The sheet while its chords are being checked. Null while it's being typed. */
    var draft by rememberSaveable(stateSaver = draftSaver) { mutableStateOf<ChordSheet?>(null) }
    var tabLines by rememberSaveable { mutableStateOf(0) }
    var changed by rememberSaveable { mutableStateOf(false) }
    var opened by rememberSaveable { mutableStateOf(start == ChordsStart.New) }
    LaunchedEffect(Unit) {
        if (opened) return@LaunchedEffect
        val sheet = chords.sheetNow(trackId) ?: return@LaunchedEffect onBack()
        if (start == ChordsStart.Move) draft = sheet else text = ChordText.write(sheet)
        opened = true
    }
    var leaving by rememberSaveable { mutableStateOf(false) }
    val leave = { if (changed) leaving = true else onBack() }
    if (leaving) ConfirmDialog("Leave without saving?", "What you've changed will be lost.", "Leave", onBack) { leaving = false }
    val back = {
        val sheet = draft
        if (sheet == null || start == ChordsStart.Move) {
            leave()
        } else {
            // With any chords that were moved.
            text = ChordText.write(sheet)
            draft = null
        }
    }
    BackHandler { back() }
    val read = remember(text) { ChordText.read(text) }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(song.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    if (draft == null || start == ChordsStart.Move) IconButton(onClick = leave) { Icon(EarshotIcons.Close, contentDescription = "Leave without saving") }
                    else IconButton(onClick = back) { Icon(EarshotIcons.Back, contentDescription = "Back to the text") }
                },
                actions = {
                    val sheet = draft
                    if (sheet == null) {
                        TextButton(onClick = { tabLines = read.tabLines; draft = read.sheet }, enabled = read.hasChords) { Text("Next") }
                    } else {
                        TextButton(
                            onClick = {
                                // Moving chords leaves the lines as they were, times and all.
                                if (start == ChordsStart.Move) chords.save(trackId, sheet) else chords.saveTyped(song, sheet)
                                onBack()
                            },
                            enabled = sheet.names.isNotEmpty(),
                        ) { Text("Save") }
                    }
                },
            )
        },
    ) { pad ->
        Box(Modifier.padding(pad).consumeWindowInsets(pad).imePadding().fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            val sheet = draft
            when {
                !opened -> Unit
                sheet != null -> CheckChords(sheet, tabLines, Modifier.widthIn(max = 720.dp)) { draft = it; changed = true }
                else -> SheetText(
                    text,
                    { text = it.take(MOST_TEXT); changed = true },
                    replaces = start == ChordsStart.New && replacing?.sheet != null,
                    noChords = text.isNotBlank() && !read.hasChords,
                    Modifier.widthIn(max = 720.dp),
                )
            }
        }
    }
}

private val draftSaver = listSaver<ChordSheet?, String>(save = { listOfNotNull(it?.write()) }, restore = { ChordSheet.read(it.first()) })

@Composable
private fun SheetText(text: String, onText: (String) -> Unit, replaces: Boolean, noChords: Boolean, modifier: Modifier) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val colours = MaterialTheme.colorScheme
    val mono = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
    Column(modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                when {
                    noChords -> "There are no chords here yet. Put them in a line above the words, or in brackets, such as [G]Fold the [D]morning."
                    replaces -> "This takes the place of the chord sheet this song has. Lines with the same words keep their times."
                    else -> "Put the chords in a line above the words, or in brackets among them. You can move them next."
                },
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = colours.onSurfaceVariant,
            )
            if (text.isEmpty()) {
                TextButton(onClick = {
                    scope.launch { clipboard.getClipEntry()?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.let { onText(it.toString()) } }
                }) { Text("Paste") }
            }
        }
        BasicTextField(
            text,
            onText,
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(colours.surfaceContainer, RoundedCornerShape(14.dp))
                .verticalScroll(rememberScrollState())
                // The chords are only above their words if long lines don't wrap.
                .horizontalScroll(rememberScrollState())
                .padding(14.dp)
                .semantics { contentDescription = "Chord sheet" },
            textStyle = mono.copy(color = colours.onSurface),
            cursorBrush = SolidColor(colours.primary),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, autoCorrectEnabled = false),
            decorationBox = { field ->
                Box {
                    if (text.isEmpty()) Text(EXAMPLE, style = mono, color = colours.outline)
                    field()
                }
            },
        )
    }
}

/** A chord on its way to another word. */
private data class Dragged(val line: Int, val chord: Int, val by: Offset, val over: Pair<Int, Int>?)

/** The sheet as it will look, where chords can be dragged to other words. */
@Composable
private fun CheckChords(sheet: ChordSheet, tabLines: Int, modifier: Modifier, onChange: (ChordSheet) -> Unit) {
    val colours = MaterialTheme.colorScheme
    /** Where each word is on the screen, by its line and number. Lines that have scrolled away aren't here. */
    val places = remember { HashMap<Pair<Int, Int>, LayoutCoordinates>() }
    var dragged by remember { mutableStateOf<Dragged?>(null) }
    /** The chord that's being changed, or a new one if there's no number. */
    var editing by rememberSaveable { mutableStateOf<Triple<Int, Int, Int?>?>(null) }
    val now by rememberUpdatedState(sheet)
    val change by rememberUpdatedState(onChange)
    val nameHeight = with(LocalDensity.current) { (TEXT_SIZE * 1.3f).sp.toPx() }

    fun wordAt(point: Offset): Pair<Int, Int>? = places.entries.filter { it.value.isAttached }.minByOrNull { (_, place) ->
        // A chord is dropped above a word, so that counts as being on it.
        val box = place.boundsInRoot().let { Rect(it.left, it.top - nameHeight, it.right, it.bottom) }
        val down = maxOf(box.top - point.y, point.y - box.bottom, 0f)
        val across = maxOf(box.left - point.x, point.x - box.right, 0f)
        down * 3 + across + abs(box.center.y - point.y) * 0.01f
    }?.key

    editing?.let { (line, word, chord) ->
        val placed = chord?.let { sheet.lines[line].chords.getOrNull(it) }
        ChordDialog(
            placed?.name,
            onName = { name -> onChange(if (chord == null) sheet.plus(line, word, name) else sheet.renamed(line, chord, name)) },
            onRemove = if (chord == null) null else ({ onChange(sheet.without(line, chord)) }),
            // The same as dragging it, for anyone who can't.
            onEarlier = if (placed == null || placed.word == 0) null else ({ onChange(sheet.moved(line, chord, line, placed.word - 1)) }),
            onLater = if (placed == null || placed.word >= sheet.lines[line].words.size) null else ({ onChange(sheet.moved(line, chord, line, placed.word + 1)) }),
        ) { editing = null }
    }

    LazyColumn(modifier.fillMaxSize().semantics { contentDescription = "Preview" }, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp)) {
        item {
            Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "Check that each chord is above the right word. Drag a chord to move it, or tap it to change it. Tap a word to add one.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colours.onSurfaceVariant,
                )
                if (tabLines > 0) {
                    Text(
                        "$tabLines ${if (tabLines == 1) "line" else "lines"} of tab left out. You can add tabs with Score in the player.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colours.secondary,
                    )
                }
            }
        }
        itemsIndexed(sheet.lines) { index, line ->
            DisposableEffect(index, line.words.size) { onDispose { places.keys.removeAll { it.first == index } } }
            val isHeading = line.chords.isEmpty() && line.text.startsWith('[')
            ChordWords(
                line,
                if (isHeading) TEXT_SIZE * 3 / 4 else TEXT_SIZE,
                if (isHeading) colours.onSurfaceVariant else colours.onSurface,
                // The chord that's being dragged goes over the other lines.
                Modifier.fillMaxWidth().zIndex(if (dragged?.line == index) 1f else 0f).padding(vertical = 6.dp),
                word = { word ->
                    if (isHeading) Modifier
                    else Modifier
                        .onGloballyPositioned { places[index to word] = it }
                        .background(if (dragged?.over == index to word) colours.secondaryContainer else Color.Transparent, RoundedCornerShape(6.dp))
                        .clickable(onClickLabel = "Add a chord here") { editing = Triple(index, word, null) }
                        .then(if (word == line.words.size) Modifier.semantics { contentDescription = "End of the line" } else Modifier)
                },
                showsEnd = !isHeading && line.words.isNotEmpty(),
            ) { chord ->
                val name = line.chords[chord].name
                val moving = dragged?.takeIf { it.line == index && it.chord == chord }
                var place by remember { mutableStateOf<LayoutCoordinates?>(null) }
                Box(
                    Modifier
                        .onGloballyPositioned { place = it }
                        .pointerInput(index, chord, line.hasOnlyChords) {
                            // Chords without words have nowhere to go.
                            if (line.hasOnlyChords) return@pointerInput
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false) // It counts as a tap too, until it moves.
                                fun moveTo(event: PointerInputChange) {
                                    event.consume()
                                    // From where the finger came down, so that the chord stays under it.
                                    val by = event.position - down.position
                                    val from = place?.takeIf { it.isAttached }?.boundsInRoot() ?: return
                                    // The start of the chord's name is what goes above the start of the word.
                                    dragged = Dragged(index, chord, by, wordAt(Offset(from.left + nameHeight / 4, from.center.y) + by))
                                }
                                val start = awaitTouchSlopOrCancellation(down.id) { event, _ -> event.consume() } ?: return@awaitEachGesture
                                try {
                                    moveTo(start)
                                    if (drag(start.id, ::moveTo)) dragged?.over?.let { (toLine, word) -> change(now.moved(index, chord, toLine, word)) }
                                } finally {
                                    dragged = null
                                }
                            }
                        }
                        .graphicsLayer { moving?.let { translationX = it.by.x; translationY = it.by.y } }
                        .background(if (moving != null) colours.primary else colours.surfaceContainerHigh, RoundedCornerShape(6.dp))
                        .clickable(onClickLabel = "Change this chord") { editing = Triple(index, line.chords[chord].word, chord) }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) { ChordName(name, TEXT_SIZE, now = moving != null) }
            }
        }
    }
}

@Composable
private fun ChordDialog(before: String?, onName: (String) -> Unit, onRemove: (() -> Unit)?, onEarlier: (() -> Unit)?, onLater: (() -> Unit)?, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(before.orEmpty()) }
    val written = name.trim()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (before == null) "Add a chord" else "Change ${Chord.pretty(before)}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(
                    name,
                    { name = it },
                    Modifier.fillMaxWidth(),
                    label = { Text("Chord") },
                    supportingText = { Text(if (written.isEmpty() || Chord.isName(written)) "Such as G, F#m7 or D/F#" else "That isn't a chord Earshot can read") },
                    isError = written.isNotEmpty() && !Chord.isName(written),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, autoCorrectEnabled = false),
                )
                if (before != null) {
                    if (onEarlier != null) TextButton(onClick = { onEarlier(); onDismiss() }) { Text("Move to the word before") }
                    if (onLater != null) TextButton(onClick = { onLater(); onDismiss() }) { Text("Move to the word after") }
                    if (onRemove != null) TextButton(onClick = { onRemove(); onDismiss() }) { Text("Remove this chord") }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (written != before) onName(written); onDismiss() }, enabled = Chord.isName(written)) { Text(if (before == null) "Add" else "Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private const val TEXT_SIZE = 18
/** More than any song has. Android can't keep much more than this while the phone turns. */
private const val MOST_TEXT = 50_000
private const val EXAMPLE = """[Verse 1]
G                D
Fold the morning into sails
Em           C
Let the river take it"""
