@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.varunvf.player.ui

import android.animation.ValueAnimator
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.data.Lyrics
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.data.TypedLyrics
import io.github.varunvf.player.data.hasWords
import io.github.varunvf.player.data.isSung
import io.github.varunvf.player.data.roomFor
import io.github.varunvf.player.data.shifted
import io.github.varunvf.player.data.untimed
import io.github.varunvf.player.data.withLines
import io.github.varunvf.player.data.withTime
import io.github.varunvf.player.data.withWords
import io.github.varunvf.player.data.without
import io.github.varunvf.player.data.withoutTimes
import kotlin.math.sin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** What the player's lyrics can open. */
class LyricsActions(val onType: (Track) -> Unit, val onEdit: (Track) -> Unit, val onSync: (Track) -> Unit)

/** The top of the player's lyrics: a way to time them if that isn't done, and what else can be done with them. */
@Composable
fun LyricsTools(vm: MainViewModel, track: Track, found: SongLyrics?, actions: LyricsActions) {
    val pick = pickLyrics(vm, track)
    val lyrics = found?.lyrics ?: return
    val untimed = lyrics.untimed
    val narrow = LocalConfiguration.current.run { screenWidthDp / fontScale } < LEAST_FOR_NAMES
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (untimed > 0) {
            PaneButton(if (narrow) "Sync" else if (lyrics.synced) "Time $untimed ${if (untimed == 1) "line" else "lines"}" else "Sync with song", EarshotIcons.Timer, Modifier.weight(1f, fill = false)) { actions.onSync(track) }
        }
        OverflowMenu(
            listOfNotNull(
                "Edit lyrics" to { actions.onEdit(track) },
                "Type or paste new ones" to { actions.onType(track) },
                "Use another file" to pick,
                if (found.addedByUser) "Remove these lyrics" to { vm.removeLyrics(track) } else null,
            ),
            description = "Options for the lyrics",
        )
    }
}

/** Lyrics that follow the song if they have times. Tapping a line goes there. */
@Composable
fun LyricsPane(vm: MainViewModel, track: Track, found: SongLyrics?, position: () -> Long, actions: LyricsActions) {
    val pick = pickLyrics(vm, track)
    val lyrics = (found ?: return).lyrics // Null while the file is being read.
    if (lyrics == null) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("No lyrics in this song's file", color = MaterialTheme.colorScheme.onSurfaceVariant)
            MainButton("Type or paste lyrics", { actions.onType(track) })
            QuietButton("Add an .lrc or text file", pick)
        }
        return
    }
    val state by vm.player.state.collectAsStateWithLifecycle()
    LyricLines(lyrics, track.durationMs, state.isPlaying, position, onSeek = vm.player::seekTo)
}

@Composable
private fun pickLyrics(vm: MainViewModel, track: Track): () -> Unit {
    // File managers disagree on the type of an .lrc file, so allow any and check the contents.
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.addLyrics(track, uri)
    }
    return { pick.launch(arrayOf("*/*")) }
}

@Composable
internal fun LyricLines(written: Lyrics, songMs: Long, playing: Boolean, position: () -> Long, onSeek: (Long) -> Unit) {
    val lyrics = remember(written) { written.withIntro() }
    val gaps = remember(lyrics, songMs) { lyrics.gaps(songMs).associateBy { it.first } }
    val current by remember(lyrics) { derivedStateOf { if (lyrics.synced) lyrics.lineAt(position()) else -1 } }
    val list = rememberLazyListState()
    LaunchedEffect(lyrics, current) {
        // Leaves the list alone while the user is scrolling through it.
        if (current >= 0 && !list.isScrollInProgress) {
            list.animateScrollToItem(current, scrollOffset = -list.layoutInfo.viewportSize.height / 3)
        }
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        state = list,
        contentPadding = PaddingValues(horizontal = 28.dp, vertical = 16.dp),
    ) {
        itemsIndexed(lyrics.lines) { index, line ->
            val time = line.timeMs
            val gap = gaps[index]
            if (gap != null && time != null) {
                val now = current in gap
                Box(Modifier.fillMaxWidth().clickable { onSeek(time) }.padding(vertical = 8.dp)) {
                    MusicNotes(moving = now && playing, lit = now)
                }
                return@itemsIndexed
            }
            Text(
                line.text.ifEmpty { " " },
                // Not in the lettering of headings, which the song's title just below has.
                style = MaterialTheme.typography.run { if (lyrics.synced) titleMedium.copy(fontSize = 19.sp, lineHeight = 27.sp) else bodyLarge },
                color = when {
                    !lyrics.synced -> MaterialTheme.colorScheme.onSurface
                    index == current -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (time != null) Modifier.clickable { onSeek(time) } else Modifier)
                    .padding(vertical = if (lyrics.synced) 8.dp else 2.dp),
            )
        }
    }
}

/** Stands for music without singing. The notes bob up and down one after another, though not to the beat. */
@Composable
private fun MusicNotes(moving: Boolean, lit: Boolean) {
    val animated = remember { ValueAnimator.areAnimatorsEnabled() }
    var seconds by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(moving && animated) {
        if (!moving || !animated) return@LaunchedEffect
        // Goes on from where they stopped when the song was paused.
        val before = seconds
        val start = withInfiniteAnimationFrameNanos { it }
        while (true) withInfiniteAnimationFrameNanos { seconds = before + (it - start) / 1e9f }
    }
    val colour = MaterialTheme.colorScheme.run { if (lit) primary else onSurfaceVariant }
    // As tall as a line of words, whatever size the user's text is.
    val height = with(LocalDensity.current) { 27.sp.toDp() }
    Canvas(Modifier.size(height * (NOTES * NOTE_APART), height).semantics { contentDescription = "Instrumental" }) {
        for (i in 0 until NOTES) {
            val lift = if (lit) sin(seconds * 3.2f - i * 0.9f) * 0.1f else 0f
            translate(left = i * NOTE_APART * size.height, top = -lift * size.height) { musicNote(size.height, colour) }
        }
    }
}

/** Draws a quaver in the first part of a line that's [tall]. */
private fun DrawScope.musicNote(tall: Float, colour: Color) {
    fun at(x: Float, y: Float) = Offset(x * tall, y * tall)
    val head = at(0.21f, 0.76f)
    rotate(-20f, head) { drawOval(colour, head - at(0.19f, 0.135f), Size(0.38f * tall, 0.27f * tall)) }
    val top = at(0.37f, 0.26f)
    drawLine(colour, at(0.37f, 0.76f), top, 0.075f * tall, StrokeCap.Round)
    val flag = Path().apply {
        moveTo(top.x, top.y)
        quadraticTo(0.4f * tall, 0.4f * tall, 0.57f * tall, 0.46f * tall)
    }
    drawPath(flag, colour, style = Stroke(0.09f * tall, cap = StrokeCap.Round))
}

/**
 * For typing or pasting all of a song's lyrics. The song may end meanwhile, so this is a screen of its own and not part
 * of the player. Lyrics that are there already are changed with [EditLyricsScreen].
 */
@Composable
fun TypeLyricsScreen(vm: MainViewModel, trackId: Long, onBack: () -> Unit) {
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    val song = tracks.firstOrNull { it.id == trackId } ?: return
    val replacing by produceState(false) { value = vm.lyricsNow(song) != null }
    var text by rememberSaveable { mutableStateOf("") }
    var leaving by rememberSaveable { mutableStateOf(false) }
    val leave = { if (text.isBlank()) onBack() else leaving = true }
    BackHandler { leave() }
    if (leaving) ConfirmDialog("Leave without saving?", "The lyrics you've typed will be lost.", "Leave", onBack) { leaving = false }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(song.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = leave) { Icon(EarshotIcons.Close, contentDescription = "Leave without saving") } },
                actions = {
                    TextButton(
                        onClick = {
                            TypedLyrics.enter(text)?.let { vm.replaceLyrics(song, it) }
                            onBack()
                        },
                        enabled = text.isNotBlank(),
                    ) { Text("Save") }
                },
            )
        },
    ) { pad ->
        Box(Modifier.padding(pad).consumeWindowInsets(pad).imePadding().fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = MOST_WIDTH).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        (if (replacing) "These take the place of the lyrics this song has. " else "") +
                            "You can make them follow the song afterwards. If what you paste has times, such as [00:12.50], it will straight away.",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (text.isEmpty()) {
                        TextButton(onClick = {
                            scope.launch {
                                val copied = clipboard.getClipEntry()?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text
                                if (copied != null) text = copied.take(MOST_TEXT).toString()
                            }
                        }) { Text("Paste") }
                    }
                }
                BasicTextField(
                    text,
                    { text = it.take(MOST_TEXT) },
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(14.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp)
                        .semantics { contentDescription = "Lyrics" },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    decorationBox = { field ->
                        Box {
                            if (text.isEmpty()) Text("One line for each line of the song", color = MaterialTheme.colorScheme.outline)
                            field()
                        }
                    },
                )
            }
        }
    }
}

/**
 * For changing a song's lyrics, a line at a time: its words, when it begins, and which lines there are. Whatever
 * happens to a line, the others keep their times. With [tapAlong] the song starts playing, for timing the lines that
 * have no time yet. Practice mode is on, so that the song can be slowed down.
 */
@Composable
fun EditLyricsScreen(vm: MainViewModel, trackId: Long, tapAlong: Boolean, onBack: () -> Unit) {
    val practised = rememberPractisedSong(vm, trackId, onBack)
    val song = practised.song ?: return
    val timer = rememberLineTimer(vm, trackId, { it: Lyrics -> it }) { vm.saveLyrics(song, it) }
    LaunchedEffect(Unit) {
        val found = vm.lyricsNow(song) ?: return@LaunchedEffect practised.leave()
        timer.open(found, tapAlong)
    }
    val lyrics = timer.content ?: return
    val picked = timer.picked
    val chosen = timer.chosen
    timer.FollowSong()

    var writing by rememberSaveable(stateSaver = Writing.Saver) { mutableStateOf<Writing?>(null) }
    writing?.let { place ->
        WordsDialog(lyrics, place, { words ->
            if (place.isNew) {
                timer.change(lyrics.withLines(place.line, words), place.line)
                timer.pick(place.line)
            } else {
                timer.change(lyrics.withWords(place.line, words), place.line)
            }
        }) { writing = null }
    }

    val wide = LocalConfiguration.current.screenWidthDp >= WIDE_DP
    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(song.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = practised.leave) { Icon(EarshotIcons.Back, contentDescription = "Back") } },
                actions = {
                    if (lyrics.synced) {
                        OverflowMenu(
                            listOf(
                                "All lines 0.1 s earlier" to { timer.change(lyrics.shifted(-NUDGE_MS), picked) },
                                "All lines 0.1 s later" to { timer.change(lyrics.shifted(NUDGE_MS), picked) },
                                "Clear all times" to {
                                    timer.startOver(lyrics.withoutTimes(0))
                                },
                            ),
                        )
                    }
                },
            )
        },
        snackbarHost = { MessageHost(vm) },
        bottomBar = {
            PractiseControls(vm, {
                TapAlong(vm, timer, wide, "Tap a line to change its words or time, or to add or remove lines.", onTap = timer.tap { line, at -> lyrics.withTime(line, at) }, onDone = practised.leave)
            }, moves = true) { practice ->
                StopLooping(vm, practice)
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            TimedLines(
                lyrics, picked, chosen, { timer.position }, song.durationMs,
                onPick = timer::toggle,
                onTime = { line, at -> timer.change(lyrics.withTime(line, at), line) },
                onWrite = { writing = it },
                onRemove = { line ->
                    val rest = lyrics.without(line)
                    timer.change(rest, line.coerceAtMost(rest.lines.lastIndex))
                },
                onClear = { lines -> timer.change(lyrics.withoutTimes(lines.first, lines.last), lines.first) },
                Modifier.widthIn(max = MOST_WIDTH),
            )
        }
    }
}

/** Every line with its time. The picked one has a frame, and what can be changed about it. The one being sung is in colour. */
@Composable
private fun TimedLines(
    lyrics: Lyrics,
    picked: Int?,
    chosen: Boolean,
    position: () -> Long,
    durationMs: Long,
    onPick: (Int) -> Unit,
    onTime: (line: Int, at: Long) -> Unit,
    onWrite: (Writing) -> Unit,
    onRemove: (Int) -> Unit,
    onClear: (IntRange) -> Unit,
    modifier: Modifier,
) {
    val sung by remember(lyrics) { derivedStateOf { lyrics.lineAt(position()) } }
    val list = rememberLazyListState()
    val shown = picked ?: sung
    LaunchedEffect(shown) {
        if (shown >= 0 && !list.isScrollInProgress) list.animateScrollToItem(shown, scrollOffset = -list.layoutInfo.viewportSize.height / 3)
    }
    var typing by rememberSaveable { mutableStateOf<Int?>(null) }
    val colours = MaterialTheme.colorScheme
    LazyColumn(modifier.fillMaxSize(), list, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
        itemsIndexed(lyrics.lines) { index, line ->
            val time = line.timeMs
            val isPicked = index == picked
            val shape = RoundedCornerShape(12.dp)
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(if (isPicked) colours.surfaceContainerHigh else Color.Transparent)
                    .border(1.5.dp, if (isPicked) colours.secondary else Color.Transparent, shape)
                    .clickable(onClickLabel = if (isPicked && chosen) "Let go of this line" else "Change this line") { onPick(index) }
                    .semantics { if (isPicked) stateDescription = if (chosen) "Picked" else "Next to tap" else if (index == sung) stateDescription = "Being sung" }
                    .padding(horizontal = 10.dp, vertical = if (line.isSung) 8.dp else 4.dp),
            ) {
                Row {
                    Text(
                        when {
                            time != null -> formatTenths(time)
                            !line.isSung -> ""
                            else -> if (lyrics.synced) "No time" else "–"
                        },
                        Modifier.widthIn(min = 60.dp).alignByBaseline(),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (time == null && lyrics.synced) colours.secondary else colours.onSurfaceVariant,
                    )
                    val isGap = line.text.isEmpty() && (time != null || isPicked)
                    Text(
                        if (isGap) "Gap" else line.text,
                        Modifier.weight(1f).alignByBaseline(),
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp, lineHeight = 25.sp),
                        color = when {
                            index == sung -> colours.primary
                            isGap -> colours.outline
                            isPicked -> colours.onSurface
                            else -> colours.onSurfaceVariant
                        },
                    )
                }
                if (isPicked && chosen) {
                    LineTools(
                        lyrics, index, durationMs, position,
                        onTime = { onTime(index, it) },
                        onTypeTime = { typing = index },
                        onWrite = onWrite,
                        onRemove = { onRemove(index) },
                        onClear = onClear,
                    )
                }
            }
        }
    }
    typing?.let { index ->
        val time = lyrics.lines.getOrNull(index)?.timeMs
        if (time == null) typing = null
        else TimeDialog("This line starts at", time, lyrics.roomFor(index).within(durationMs), { onTime(index, it) }) { typing = null }
    }
}

/** What can be changed about a line. */
@Composable
private fun LineTools(
    lyrics: Lyrics,
    index: Int,
    durationMs: Long,
    position: () -> Long,
    onTime: (Long) -> Unit,
    onTypeTime: () -> Unit,
    onWrite: (Writing) -> Unit,
    onRemove: () -> Unit,
    onClear: (IntRange) -> Unit,
) {
    val time = lyrics.lines[index].timeMs
    val room = lyrics.roomFor(index).within(durationMs)
    val last = lyrics.lines.lastIndex
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (time != null) {
            StepButton("When this line starts", more = false, enabled = time > room.first) { onTime((time - NUDGE_MS).coerceIn(room)) }
            TypedValue("This line starts at", formatTenths(time), Modifier.widthIn(min = 80.dp), onClick = onTypeTime)
            StepButton("When this line starts", more = true, enabled = time < room.last) { onTime((time + NUDGE_MS).coerceIn(room)) }
        } else {
            Text("No time yet", Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // Where the song is if that fits, or else somewhere between the lines around it, to nudge or type over.
            TextButton(onClick = { onTime(position().takeIf { it in room } ?: ((room.first + minOf(room.last, room.first + GUESS_MS * 2)) / 2)) }) { Text("Set a time") }
        }
        Spacer(Modifier.weight(1f))
        val clear = listOfNotNull(
            if (time != null) "Clear this time" to { onClear(index..index) } else null,
            if (lyrics.lines.drop(index + 1).any { it.timeMs != null }) "Clear times from here on" to { onClear(index..last) } else null,
        )
        if (clear.isNotEmpty()) OverflowMenu(clear, description = "Options for this line's time")
    }
    FlowRow {
        TextButton(onClick = { onWrite(Writing(index, isNew = false)) }) { ToolLabel(EarshotIcons.Edit, "Words") }
        Box {
            var adding by remember { mutableStateOf(false) }
            TextButton(onClick = { adding = true }) { ToolLabel(EarshotIcons.Plus, "Add line") }
            DropdownMenu(adding, onDismissRequest = { adding = false }) {
                for ((label, at) in listOf("Above this line" to index, "Below this line" to index + 1)) {
                    DropdownMenuItem(text = { Text(label) }, onClick = { adding = false; onWrite(Writing(at, isNew = true)) })
                }
            }
        }
        // Lyrics need some words. All of them can be removed from the player.
        TextButton(onClick = onRemove, enabled = lyrics.without(index).hasWords) { ToolLabel(EarshotIcons.Bin, "Remove") }
    }
}

@Composable
private fun ToolLabel(icon: ImageVector, text: String) {
    Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
    Text(text, Modifier.padding(start = 6.dp), maxLines = 1)
}

/** A line whose words are being typed. A new one goes before the line that's there now. */
private data class Writing(val line: Int, val isNew: Boolean) {
    companion object {
        val Saver = listSaver<Writing?, Int>(
            save = { if (it == null) emptyList() else listOf(it.line, if (it.isNew) 1 else 0) },
            restore = { (line, new) -> Writing(line, new == 1) },
        )
    }
}

@Composable
private fun WordsDialog(lyrics: Lyrics, place: Writing, onSave: (List<String>) -> Unit, onDismiss: () -> Unit) {
    val line = if (place.isNew) null else lyrics.lines.getOrNull(place.line)
    val before = line?.text.orEmpty()
    var text by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(before, TextRange(before.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val words = TypedLyrics.words(text.text.take(MOST_TEXT))
    val fits = place.isNew || lyrics.withWords(place.line, words).hasWords
    val time = line?.timeMs
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (place.isNew) "New line" else "Words of this line") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Words") },
                    supportingText = { Text("Leave it empty for a gap") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                Text(
                    when {
                        place.isNew -> "It has no time until you set one. The other lines keep theirs."
                        time != null -> "It still starts at ${formatTenths(time)}."
                        else -> "It has no time yet."
                    } + if (words.size > 1) " Each new line here becomes a line of its own, without a time." else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    if (place.isNew || words != listOf(before)) onSave(words)
                },
                enabled = fits,
            ) { Text(if (place.isNew) "Add" else "Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Not past the end of the song, unless its length is wrong and there are lines after that. */
internal fun LongRange.within(durationMs: Long) = first..minOf(last, if (durationMs > 0) maxOf(durationMs, first) else Long.MAX_VALUE)

private const val NOTES = 3
/** From one music note to the next, as a part of how tall they are. */
private const val NOTE_APART = 0.85f
/** Lines are easier to read if they don't stretch across a whole tablet. */
private val MOST_WIDTH = 720.dp
/** How wide a screen has to be for the longer names of buttons, for text of the usual size. */
private const val LEAST_FOR_NAMES = 360
/** More than any song has. Android can't keep much more than this while the phone turns. */
private const val MOST_TEXT = 100_000
private const val NUDGE_MS = 100L
/** How long after the line before it a new line is taken to start. */
private const val GUESS_MS = 2_000L
