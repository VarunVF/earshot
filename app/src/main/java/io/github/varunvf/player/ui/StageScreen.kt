package io.github.varunvf.player.ui

import android.view.KeyEvent
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.MainActivity
import io.github.varunvf.player.data.Lyrics
import io.github.varunvf.player.data.Note
import io.github.varunvf.player.data.PlaylistTrack
import io.github.varunvf.player.data.SongTuning
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.data.formatDuration
import io.github.varunvf.player.playback.Pedal
import io.github.varunvf.player.playback.PedalAction
import io.github.varunvf.player.playback.PlayerUiState
import io.github.varunvf.player.playback.StageOptions
import java.util.UUID
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/** Different each time Android starts Earshot. */
private val thisRun = UUID.randomUUID().toString()

private val quiet = Color(0xFFB8B8C0)

/** For notes. Not from the theme, whose colours can be too dark to read on black. */
private val cue = Color(0xFFFF8A6B)

/**
 * A playlist as a setlist: this song, its note and lyrics, and the one after, in type that can
 * be read from a stand. The screen stays on and a foot pedal can work it.
 */
@Composable
fun StageScreen(vm: MainViewModel, playlistId: Long, onOpenTuner: (Track) -> Unit, onBack: () -> Unit) {
    val saved by remember(playlistId) { vm.playlistTracks(playlistId) }.collectAsStateWithLifecycle(null)
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val name = playlists?.firstOrNull { it.id == playlistId }?.name
    val state by vm.player.state.collectAsStateWithLifecycle()
    val playsOn by vm.stagePlaysOn.collectAsStateWithLifecycle()
    val explained by vm.stageExplained.collectAsStateWithLifecycle()
    val songs = saved?.filter { !it.track.isMissing }
    // Once Android has closed Earshot, the queue is back without how each song starts and ends.
    var preparedBy by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(songs == null, name == null) {
        if (preparedBy == thisRun || songs == null || name == null) return@LaunchedEffect
        vm.player.awaitQueue()
        vm.player.prepareSetlist(songs, name)
        preparedBy = thisRun
    }
    DisposableEffect(playsOn) {
        vm.onStage(true)
        onDispose { vm.onStage(false) }
    }
    KeepScreenOn()

    val lyrics = rememberLazyListState()
    val scope = rememberCoroutineScope()
    fun scroll(pages: Float) {
        scope.launch { lyrics.animateScrollBy(lyrics.layoutInfo.viewportSize.height * pages) }
    }
    fun act(action: PedalAction) {
        when (action) {
            PedalAction.PlayPause -> vm.player.togglePlay()
            PedalAction.Next -> vm.player.next()
            PedalAction.Previous -> vm.player.previousSong()
            PedalAction.Restart -> vm.player.seekTo(songs?.getOrNull(state.index)?.stageStartMs ?: 0)
            PedalAction.ScrollDown -> scroll(0.75f)
            PedalAction.ScrollUp -> scroll(-0.75f)
            PedalAction.Nothing -> Unit
        }
    }
    PedalKeys(vm, ::act)
    val onHeadset by rememberUpdatedState(::act)
    LaunchedEffect(Unit) { vm.stageActions.collect { onHeadset(it) } }

    CompositionLocalProvider(LocalContentColor provides Color.White) {
        Box(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
            val current = songs?.getOrNull(state.index)?.takeIf { it.track.id.toString() == state.mediaId }
            when {
                songs == null -> Unit
                songs.isEmpty() -> Text("No songs to play in this playlist", Modifier.align(Alignment.Center))
                current != null -> Setlist(vm, songs, current, state, lyrics)
            }
            Row(Modifier.align(Alignment.TopEnd)) {
                // The tuner stops the music, so it's out of reach while a song plays.
                if (current != null && !state.isPlaying) {
                    IconButton(onClick = { onOpenTuner(current.track) }) { Icon(EarshotIcons.Tuner, contentDescription = "Tuner") }
                }
                IconButton(onClick = onBack) { Icon(Icons.Filled.Close, contentDescription = "Leave stage mode") }
            }
        }
    }
    // It goes away even if a full phone can't remember that.
    var dismissed by rememberSaveable { mutableStateOf(false) }
    if (explained == false && !dismissed) StageExplanation {
        dismissed = true
        vm.setStageExplained()
    }
}

/** Says what stage mode is for, the first time it's opened. */
@Composable
private fun StageExplanation(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Stage mode") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("For performing or rehearsing with this playlist as your setlist.")
                StagePoint(EarshotIcons.Lyrics, "Easy to read from a stand", "The title, lyrics and your notes on the song are in large type, and the screen stays on. Notes at a moment appear when the song gets there.")
                StagePoint(EarshotIcons.Queue, "One song at a time", "You see what's next. Earshot waits for you after each song, unless you change that in Settings.")
                StagePoint(EarshotIcons.Play, "Hands-free", "Start and pause with a Bluetooth foot pedal or headset buttons. Settings has more they can do.")
                StagePoint(EarshotIcons.Note, "Set up each song", "In the playlist, tap the three dots beside a song, then On stage, to choose where it starts, how loud it is and what happens after it. Add notes in the player.")
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Got it") } },
    )
}

@Composable
private fun StagePoint(icon: ImageVector, title: String, about: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(about)
        }
    }
}

@Composable
private fun Setlist(
    vm: MainViewModel,
    songs: List<PlaylistTrack>,
    current: PlaylistTrack,
    state: PlayerUiState,
    lyrics: LazyListState,
) {
    var position by remember { mutableLongStateOf(0L) }
    val lifecycle = shownLifecycle()
    LaunchedEffect(state.mediaId, state.isPlaying) {
        while (true) {
            lifecycle.awaitShown()
            position = vm.player.position()
            delay(200)
        }
    }
    val next = songs.getOrNull(state.index + 1)
    key(current.entryId) {
        val notes by remember { vm.notesFor(current.track.id) }.collectAsStateWithLifecycle(emptyList())
        val tuning by remember { vm.tuningFor(current.track.id) }.collectAsStateWithLifecycle(null)
        val found by remember { vm.lyricsFor(current.track) }.collectAsStateWithLifecycle(null)
        val words = found?.lyrics?.takeIf { it.lines.isNotEmpty() }
        val general = notes.filter { it.positionMs == null }
        val reached = notes.reachedAt(position)
        BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 8.dp)) {
            if (maxHeight < 480.dp) {
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        SongHeading(current, state.index, songs.size, tuning, titleLines = 1)
                        SongNotes(general, Modifier.weight(1f))
                        ReachedNote(reached, maxLines = 2)
                        StageControls(vm, state, position, next)
                    }
                    StageLyrics(words, lyrics, { position }, Modifier.weight(1f).padding(end = 40.dp))
                }
            } else {
                val most = maxHeight * 0.3f
                Column(Modifier.fillMaxSize()) {
                    SongHeading(current, state.index, songs.size, tuning, titleLines = 3)
                    SongNotes(general, if (words == null) Modifier.weight(1f) else Modifier.heightIn(max = most))
                    if (words != null) StageLyrics(words, lyrics, { position }, Modifier.weight(1f).fillMaxWidth())
                    ReachedNote(reached, maxLines = 3)
                    StageControls(vm, state, position, next)
                }
            }
        }
    }
}

@Composable
private fun SongHeading(song: PlaylistTrack, index: Int, count: Int, tuning: SongTuning?, titleLines: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("${index + 1} of $count", color = quiet, fontSize = 18.sp, modifier = Modifier.padding(vertical = 8.dp))
        Text(
            song.track.title,
            fontSize = 40.sp,
            lineHeight = 46.sp,
            fontWeight = FontWeight.Bold,
            maxLines = titleLines,
            overflow = TextOverflow.Ellipsis,
        )
        song.track.artist?.let { Text(it, color = quiet, fontSize = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        tuning?.let { Text(it.toString(), color = cue, fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold) }
    }
}

/** The last note the song has come to by [position]. It stays up until the next. */
internal fun List<Note>.reachedAt(position: Long): Note? =
    filter { it.positionMs != null && it.positionMs <= position }.maxByOrNull { it.positionMs!! }

/** The notes about the whole song, which stay up. They scroll if there are too many to fit. */
@Composable
private fun SongNotes(notes: List<Note>, modifier: Modifier) {
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (note in notes) Text(note.text, color = cue, fontSize = 26.sp, lineHeight = 32.sp)
    }
}

/** The note on the part of the song that's playing, with the time it's for. */
@Composable
private fun ReachedNote(note: Note?, maxLines: Int) {
    val at = note?.positionMs ?: return
    Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(formatPosition(at), Modifier.alignByBaseline(), color = quiet, fontSize = 18.sp)
        Text(
            note.text,
            Modifier.alignByBaseline(),
            color = cue,
            fontSize = 26.sp,
            lineHeight = 32.sp,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun StageLyrics(lyrics: Lyrics?, list: LazyListState, position: () -> Long, modifier: Modifier) {
    val line = if (lyrics?.synced == true) lyrics.lineAt(position()) else -1
    LaunchedEffect(Unit) { list.scrollToItem(0) }
    LaunchedEffect(line) {
        if (line >= 0 && !list.isScrollInProgress) {
            list.animateScrollToItem(line, scrollOffset = -list.layoutInfo.viewportSize.height / 3)
        }
    }
    LazyColumn(modifier, state = list, contentPadding = PaddingValues(vertical = 16.dp)) {
        itemsIndexed(lyrics?.lines.orEmpty()) { index, text ->
            Text(
                text.text.ifEmpty { " " },
                fontSize = 24.sp,
                lineHeight = 32.sp,
                color = if (lyrics?.synced != true || index == line) Color.White else quiet,
                fontWeight = if (index == line) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier.padding(vertical = 2.dp),
            )
        }
    }
}

@Composable
internal fun StageControls(vm: MainViewModel, state: PlayerUiState, position: Long, next: PlaylistTrack?) {
    val nextNotes by remember(next?.track?.id) { next?.let { vm.notesFor(it.track.id) } ?: flowOf(emptyList()) }
        .collectAsStateWithLifecycle(emptyList())
    val nextTuning by remember(next?.track?.id) { next?.let { vm.tuningFor(it.track.id) } ?: flowOf(null) }
        .collectAsStateWithLifecycle(null)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                // Time left, which is what someone on stage wants to know. It gets smaller where there's little room, as a missing digit would make it wrong.
                Text("-" + formatPosition(state.durationMs - position), fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 32.sp, stepSize = 1.sp))
                Text(formatPosition(position), color = quiet, maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 18.sp, stepSize = 1.sp))
            }
            IconButton(onClick = vm.player::previousSong, modifier = Modifier.size(64.dp)) {
                Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous song", modifier = Modifier.size(40.dp))
            }
            FilledIconButton(onClick = vm.player::togglePlay, modifier = Modifier.size(80.dp)) {
                Icon(
                    if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = if (state.isPlaying) "Pause" else "Play",
                    modifier = Modifier.size(48.dp),
                )
            }
            IconButton(onClick = vm.player::next, enabled = next != null, modifier = Modifier.size(64.dp)) {
                Icon(Icons.Filled.SkipNext, contentDescription = "Next song", modifier = Modifier.size(40.dp))
            }
        }
        Text(
            if (next == null) "Last song"
            else // With its tuning and notes, to get ready.
            "Next: " + (listOfNotNull(next.track.title, nextTuning?.toString(), formatDuration(next.track.durationMs)) + nextNotes.filter { it.positionMs == null }.map { it.text.replace('\n', ' ') })
                .joinToString(" · "),
            color = quiet,
            fontSize = 20.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Sends pedal presses to [onAction] while this is on screen. */
@Composable
private fun PedalKeys(vm: MainViewModel, onAction: (PedalAction) -> Unit) {
    val activity = LocalActivity.current as? MainActivity ?: return
    val act by rememberUpdatedState(onAction)
    DisposableEffect(activity) {
        activity.keyHandler = { event ->
            val pedal = Pedal.forKey(event.keyCode)
            // Only the first of the many events that holding a pedal down makes.
            if (pedal != null && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) act(vm.pedalAction(pedal).value)
            pedal != null
        }
        onDispose { activity.keyHandler = null }
    }
}

/** How stage mode plays one song in one playlist. */
@Composable
fun StageOptionsDialog(entry: PlaylistTrack, onSave: (StageOptions) -> Unit, onDismiss: () -> Unit) {
    var start by rememberSaveable(entry.entryId) { mutableStateOf(formatPosition(entry.stageStartMs)) }
    var trim by rememberSaveable(entry.entryId) { mutableIntStateOf(entry.stageTrimDb) }
    var playsOn by rememberSaveable(entry.entryId) { mutableStateOf(entry.stagePlaysOn) }
    val startMs = parsePosition(start)?.takeIf { it < entry.track.durationMs || it == 0L }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("On stage") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("For ${entry.track.title} in stage mode, in this playlist only. Notes you add to the song in the player show there too.")
                OutlinedTextField(
                    value = start,
                    onValueChange = { start = it },
                    label = { Text("Start at") },
                    singleLine = true,
                    isError = startMs == null,
                    supportingText = if (startMs == null) ({ Text("Write a time in the song, such as 0:12") }) else null,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Volume", Modifier.weight(1f))
                    IconButton(onClick = { trim-- }, enabled = trim > StageOptions.TRIMS.first) {
                        Icon(Icons.Filled.Remove, contentDescription = "Quieter")
                    }
                    Text(if (trim == 0) "As it is" else "${if (trim > 0) "+" else "−"}${abs(trim)} dB")
                    IconButton(onClick = { trim++ }, enabled = trim < StageOptions.TRIMS.last) {
                        Icon(Icons.Filled.Add, contentDescription = "Louder")
                    }
                }
                Text("After this song")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((choice, label) in listOf(null to "As in Settings", false to "Wait", true to "Go straight on")) {
                        FilterChip(selected = playsOn == choice, onClick = { playsOn = choice }, label = { Text(label) })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onDismiss(); onSave(StageOptions(startMs ?: 0, trim, playsOn)) },
                enabled = startMs != null,
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Reads "1:05", "1:02:05" or "65". Null if it isn't a time. */
fun parsePosition(text: String): Long? {
    val parts = text.trim().ifEmpty { "0" }.split(':').map { it.toLongOrNull()?.takeIf { n -> n >= 0 } ?: return null }
    if (parts.size > 3 || parts.drop(1).any { it >= 60 }) return null
    return parts.fold(0L) { total, part -> total * 60 + part } * 1000
}
