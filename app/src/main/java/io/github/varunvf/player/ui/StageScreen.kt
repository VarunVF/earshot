package io.github.varunvf.player.ui

import android.view.KeyEvent
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledIconButton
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.MainActivity
import io.github.varunvf.player.data.PlaylistTrack
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.data.formatDuration
import io.github.varunvf.player.playback.Pedal
import io.github.varunvf.player.playback.PedalAction
import io.github.varunvf.player.playback.PlayerUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val quiet = Color(0xFFB8B8C0)

/**
 * A playlist as a setlist: this song, its note and lyrics, and the one after, in type that can
 * be read from a stand. The screen stays on and a foot pedal can work it.
 */
@Composable
fun StageScreen(vm: MainViewModel, playlistId: Long, onBack: () -> Unit) {
    val saved by remember(playlistId) { vm.playlistTracks(playlistId) }.collectAsStateWithLifecycle(null)
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val name = playlists?.firstOrNull { it.id == playlistId }?.name
    val state by vm.player.state.collectAsStateWithLifecycle()
    val playsOn by vm.stagePlaysOn.collectAsStateWithLifecycle()
    val songs = saved?.filter { !it.track.isMissing }
    var ready by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(songs == null, name == null) {
        if (ready || songs == null || name == null) return@LaunchedEffect
        vm.player.prepareSetlist(songs.map { it.track }, name)
        ready = true
    }
    DisposableEffect(playsOn) {
        vm.onStage(true)
        onDispose { vm.onStage(false) }
    }
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    val lyrics = rememberLazyListState()
    val scope = rememberCoroutineScope()
    fun scroll(pages: Float) {
        scope.launch { lyrics.animateScrollBy(lyrics.layoutInfo.viewportSize.height * pages) }
    }
    PedalKeys(vm) { action ->
        when (action) {
            PedalAction.PlayPause -> vm.player.togglePlay()
            PedalAction.Next -> vm.player.next()
            PedalAction.Previous -> vm.player.previousSong()
            PedalAction.Restart -> vm.player.seekTo(0)
            PedalAction.ScrollDown -> scroll(0.75f)
            PedalAction.ScrollUp -> scroll(-0.75f)
            PedalAction.Nothing -> Unit
        }
    }

    CompositionLocalProvider(LocalContentColor provides Color.White) {
        Box(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
            val current = songs?.getOrNull(state.index)?.takeIf { it.track.id.toString() == state.mediaId }
            when {
                songs == null -> Unit
                songs.isEmpty() -> Text("No songs to play in this playlist", Modifier.align(Alignment.Center))
                current != null -> Setlist(vm, songs, current, state, lyrics)
            }
            IconButton(onClick = onBack, modifier = Modifier.align(Alignment.TopEnd)) {
                Icon(Icons.Filled.Close, contentDescription = "Leave stage mode")
            }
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
    LaunchedEffect(state.mediaId, state.isPlaying) {
        while (true) {
            position = vm.player.position()
            delay(200)
        }
    }
    val next = songs.getOrNull(state.index + 1)
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 8.dp)) {
        if (maxHeight < 480.dp) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                    SongHeading(current, state.index, songs.size, titleLines = 1)
                    StageControls(vm, state, position, next)
                }
                key(current.entryId) { StageLyrics(vm, current.track, lyrics, { position }, Modifier.weight(1f).padding(end = 40.dp)) }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                SongHeading(current, state.index, songs.size, titleLines = 3)
                key(current.entryId) { StageLyrics(vm, current.track, lyrics, { position }, Modifier.weight(1f).fillMaxWidth()) }
                StageControls(vm, state, position, next)
            }
        }
    }
}

@Composable
private fun SongHeading(song: PlaylistTrack, index: Int, count: Int, titleLines: Int) {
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
        song.stageNote?.let { Text(it, color = MaterialTheme.colorScheme.primary, fontSize = 26.sp, lineHeight = 32.sp) }
    }
}

@Composable
private fun StageLyrics(vm: MainViewModel, track: Track, list: LazyListState, position: () -> Long, modifier: Modifier) {
    val found by remember(track.id) { vm.lyricsFor(track) }.collectAsStateWithLifecycle(null)
    val lyrics = found?.lyrics
    val line = if (lyrics?.synced == true) lyrics.lineAt(position()) else -1
    LaunchedEffect(track.id) { list.scrollToItem(0) }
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
private fun StageControls(vm: MainViewModel, state: PlayerUiState, position: Long, next: PlaylistTrack?) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                // Time left, which is what someone on stage wants to know.
                Text("-" + formatPosition(state.durationMs - position), fontSize = 32.sp, fontWeight = FontWeight.Bold)
                Text(formatPosition(position), color = quiet, fontSize = 18.sp)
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
            else "Next: " + listOfNotNull(next.track.title, next.stageNote, formatDuration(next.track.durationMs)).joinToString(" · "),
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

@Composable
fun StageNoteDialog(entry: PlaylistTrack, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable(entry.entryId) { mutableStateOf(entry.stageNote.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Stage note") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Shown in stage mode for ${entry.track.title}, in this playlist only.")
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = { Text("Capo 2, start softly") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onDismiss(); onSave(text) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
