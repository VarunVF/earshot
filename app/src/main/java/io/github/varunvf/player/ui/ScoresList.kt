package io.github.varunvf.player.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.data.LibraryViews
import io.github.varunvf.player.data.SongSort
import io.github.varunvf.player.data.SortOrder
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.data.formatDuration
import io.github.varunvf.player.score.ScoreKind

/** A score in the library's list, with the song it's for or by itself. [kind] is null if its file isn't on this phone. */
data class ScoreEntry(val track: Track, val file: String, val kind: ScoreKind?)

/** How scores can be sorted. They start with the ones that were practised or added last. */
val scoreSorts = listOf(SongSort.LastPlayed, SongSort.Title, SongSort.Artist, SongSort.DateAdded)

fun sortScores(scores: List<ScoreEntry>, order: SortOrder<SongSort>): List<ScoreEntry> {
    val byTrack = scores.associateBy { it.track.id }
    // One that was only just added is what the user wants next, though it hasn't been played yet.
    val tracks = scores.map { it.track }.let { all ->
        if (order.by == SongSort.LastPlayed) all.map { it.copy(lastPlayedAt = maxOf(it.lastPlayedAt ?: 0, if (it.isScoreOnly) it.dateAddedSec * 1000 else 0).takeIf { at -> at > 0 }) } else all
    }
    return LibraryViews.sortSongs(tracks, order).map { byTrack.getValue(it.id) }
}

private fun sortName(sort: SongSort) = if (sort == SongSort.LastPlayed) "Practised" else sort.label

/** Every score in the library, with or without a song. */
@Composable
fun ScoresList(vm: MainViewModel, query: String) {
    val sorted by vm.scores.collectAsStateWithLifecycle()
    val (order, scores) = sorted ?: return
    var adding by rememberSaveable { mutableStateOf(false) }
    var pasting by rememberSaveable { mutableStateOf(false) }
    var naming by rememberSaveable { mutableStateOf(ArrayList<String>()) }
    val pictures = rememberPicturePicker { naming = it.mapTo(ArrayList(), Uri::toString) }
    if (naming.isNotEmpty()) {
        val picked = naming.map(Uri::parse)
        NameDialog(
            "Name this score",
            confirm = "Add",
            taken = emptyList(),
            onConfirm = { vm.addScore(picked, it) },
            onDismiss = { naming = ArrayList() },
        )
    }
    // File managers don't know these types, so allow any and check the contents.
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::addScore) }
    if (adding) {
        AddScoreDialog(
            onFile = { adding = false; pick.launch(arrayOf("*/*")) },
            onPictures = { adding = false; pictures.pick() },
            onPaste = { adding = false; pasting = true },
            onDismiss = { adding = false },
        )
    }
    if (pasting) {
        TabDialog(
            before = null,
            onDone = { text, name ->
                pasting = false
                vm.addScore(text, name)
            },
            onDismiss = { pasting = false },
            named = true,
        )
    }
    if (vm.addingScore) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (scores.isEmpty()) {
        NoScores { adding = true }
        return
    }
    val shown = remember(scores, query) { scores.filter { it.track.matches(query) } }
    val player by vm.player.state.collectAsStateWithLifecycle()
    LongList(
        Modifier.fillMaxSize(),
        state = rememberTopListState(order, query),
        letterAt = { shown.getOrNull(it - 2)?.let { score -> LibraryViews.letterOf(score.track, order.by) } },
    ) {
        item(key = "add") { QuietButton("Add a score", { adding = true }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), EarshotIcons.Plus) }
        item(key = "sort") {
            SortBar(
                summary = if (shown.size == 1) "1 score" else "${shown.size} scores",
                order = order,
                options = scoreSorts,
                label = ::sortName,
                startsDescending = SongSort::startsDescending,
                onSort = vm::setScoreSort,
            )
        }
        items(shown, key = { it.track.id }) { score ->
            val track = score.track
            TrackRow(
                track = track,
                isCurrent = player.mediaId == track.id.toString(),
                onClick = { vm.openScore(track) },
                onFavourite = { vm.toggleFavourite(track) },
                menu = songMenu(vm, track),
                about = aboutScore(vm, score),
            )
        }
    }
}

/** Such as "No song · Guitar Pro · 3 parts", or the artist and what kind of score it is. */
@Composable
private fun aboutScore(vm: MainViewModel, score: ScoreEntry): String {
    val kind = score.kind?.label ?: "File not found"
    if (!score.track.isScoreOnly) return listOfNotNull(score.track.artist, kind).joinToString(" · ")
    val parts by produceState<Int?>(null, score.file) { value = vm.countParts(score.file) }
    return listOfNotNull("No song", kind, parts?.takeIf { it > 1 }?.let { "$it parts" }).joinToString(" · ")
}

@Composable
private fun NoScores(onAdd: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("No scores yet", style = MaterialTheme.typography.titleLarge)
        Text(
            "Add a tab or score to practise with, even if you don't have the song. Earshot plays its notes, or a metronome for PDFs and pictures. Scores that you add to your songs are here too.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        MainButton("Add a score", onAdd, Modifier.fillMaxWidth(), EarshotIcons.Plus)
    }
}

@Composable
private fun AddScoreDialog(onFile: () -> Unit, onPictures: () -> Unit, onPaste: () -> Unit, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Add a score") },
    text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("No song needed. You can add the recording later.")
            MainButton("Choose a file", onFile, Modifier.fillMaxWidth(), EarshotIcons.File)
            Text("Guitar Pro, MusicXML, PDF or a text tab", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            QuietButton("Choose pictures", onPictures, Modifier.fillMaxWidth(), EarshotIcons.Picture)
            QuietButton("Paste a tab", onPaste, Modifier.fillMaxWidth(), EarshotIcons.Edit)
        }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
)

/** Picks the song that a score without one is for. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddRecordingScreen(vm: MainViewModel, scoreId: Long, onBack: () -> Unit) {
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    val sorted by vm.songs.collectAsStateWithLifecycle()
    val score = tracks.firstOrNull { it.id == scoreId }
    var query by rememberSaveable { mutableStateOf("") }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? -> uri?.let { vm.addRecording(scoreId, it) } }
    val songs = remember(sorted) { sorted.items.filterNot { it.isScoreOnly } }
    val shown = remember(songs, query, score?.title) {
        val found = songs.filter { it.matches(query) && !it.isMissing }
        // The song that's called the same is most likely the one.
        found.sortedByDescending { it.title.equals(score?.title, ignoreCase = true) }
    }
    val busy = vm.addingRecording
    val leave = {
        vm.stopAddingRecording()
        onBack()
    }
    BackHandler { leave() }
    val activity = LocalActivity.current
    DisposableEffect(Unit) {
        // Another screen can cover this one too. Turning the phone only starts it again.
        onDispose { if (activity?.isChangingConfigurations != true) vm.stopAddingRecording() }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Add its recording", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { BackButton(leave) },
            )
        },
        snackbarHost = { MessageHost(vm) },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text("Listening to the song, to line the score up with it", textAlign = TextAlign.Center)
                }
                return@Column
            }
            Text(
                "Choose the song that “${score?.title.orEmpty()}” is for. The song gets the score, with its notes, loops and speed. A loop or speed that you've set for the song itself stays.",
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            QuietButton("Choose a file", { pick.launch(arrayOf("audio/*")) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), EarshotIcons.File)
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search songs, artists, albums") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            LongList(Modifier.fillMaxSize(), state = rememberTopListState(query)) {
                items(shown, key = { it.id }) { song ->
                    ListItem(
                        onClick = { vm.addRecording(scoreId, song) },
                        supportingContent = {
                            Text(listOfNotNull(song.artist, formatDuration(song.durationMs)).joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        leadingContent = { CoverArt(song, size = 52.dp) },
                    ) { Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
        }
    }
}
