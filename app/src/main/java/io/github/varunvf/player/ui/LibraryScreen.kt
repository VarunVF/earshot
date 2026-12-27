@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.varunvf.player.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.data.GroupKind
import io.github.varunvf.player.data.LibraryViews
import io.github.varunvf.player.data.Note
import io.github.varunvf.player.data.SongSort
import io.github.varunvf.player.data.Track

private enum class LibraryTab(val label: String, val searchHint: String) {
    Songs("Songs", "Search songs, albums, notes"),
    Scores("Scores", "Search scores"),
    Albums("Albums", "Search albums"),
    Artists("Artists", "Search artists"),
    Genres("Genres", "Search genres"),
    Folders("Folders", "Search folders"),
}

fun Track.matches(query: String): Boolean {
    val q = query.trim()
    return q.isEmpty() || listOfNotNull(title, artist, album).any { it.contains(q, ignoreCase = true) }
}

/** The part of a note that fits a search, with its words around it. Null if no note does. */
fun List<Note>.snippet(query: String): String? {
    val q = query.trim()
    if (q.isEmpty()) return null
    val note = firstOrNull { it.text.contains(q, ignoreCase = true) } ?: return null
    val text = note.text.replace(Regex("\\s+"), " ")
    val at = text.indexOf(q, ignoreCase = true).coerceAtLeast(0)
    // Starts at a word a little before the match, so the match shows even in a long note.
    val start = if (at <= SNIPPET_LEAD) 0 else text.indexOf(' ', at - SNIPPET_LEAD).takeIf { it in 0..<at }?.plus(1) ?: at
    val time = note.positionMs?.let { formatPosition(it) + " " }.orEmpty()
    return time + (if (start > 0) "…" else "") + text.substring(start)
}

private const val SNIPPET_LEAD = 30

@Composable
fun LibraryScreen(
    vm: MainViewModel,
    bottomBar: @Composable () -> Unit,
    onOpenTuner: () -> Unit,
    onOpenMetronome: () -> Unit,
    onScan: () -> Unit,
    onOpenGroup: (GroupKind, String) -> Unit,
) {
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(LibraryTab.Songs) }
    var query by rememberSaveable { mutableStateOf<String?>(null) }
    val tabStates = rememberSaveableStateHolder()
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.addFiles(uris)
    }
    val addFolder = rememberAddFolder(vm)
    val addFiles = { pickFiles.launch(arrayOf("audio/*")) }

    Scaffold(
        topBar = {
            MainTopBar("Library", query, { query = it }, tab.searchHint) {
                // Leaves room to type while searching.
                if (query == null) {
                    IconButton(onClick = onOpenTuner) { Icon(EarshotIcons.Tuner, contentDescription = "Tuner") }
                    IconButton(onClick = onOpenMetronome) { Icon(EarshotIcons.Metronome, contentDescription = "Metronome") }
                }
                OverflowMenu(listOf("Add files" to addFiles, "Add a folder" to addFolder, "Scan for music" to onScan))
            }
        },
        bottomBar = bottomBar,
        snackbarHost = { MessageHost(vm) },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (vm.newFileCount > 0) {
                NewFilesBanner(vm.newFileCount, onReview = onScan, onDismiss = vm::dismissNewFiles)
            }
            val hasSongs = tracks.any { !it.isScoreOnly }
            ChipRow(LibraryTab.entries, tab, LibraryTab::label, { tab = it })
            tabStates.SaveableStateProvider(tab.name) {
                val wanted = query.orEmpty()
                if (!hasSongs && tab != LibraryTab.Scores) EmptyLibrary(onScan = onScan, onAddFiles = addFiles)
                else when (tab) {
                    LibraryTab.Scores -> ScoresList(vm, wanted)
                    LibraryTab.Songs -> SongList(vm, wanted)
                    LibraryTab.Albums -> GroupList(vm, GroupKind.Albums, wanted) { onOpenGroup(GroupKind.Albums, it) }
                    LibraryTab.Artists -> GroupList(vm, GroupKind.Artists, wanted) { onOpenGroup(GroupKind.Artists, it) }
                    LibraryTab.Genres -> GroupList(vm, GroupKind.Genres, wanted) { onOpenGroup(GroupKind.Genres, it) }
                    LibraryTab.Folders -> GroupList(vm, GroupKind.Folders, wanted) { onOpenGroup(GroupKind.Folders, it) }
                }
            }
        }
    }
}

/** The songs with a heart. */
@Composable
fun FavouritesScreen(vm: MainViewModel, bottomBar: @Composable () -> Unit) {
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf<String?>(null) }
    Scaffold(
        topBar = { MainTopBar("Favourites", query, { query = it }, LibraryTab.Songs.searchHint) },
        bottomBar = bottomBar,
        snackbarHost = { MessageHost(vm) },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (tracks.none { it.favourite }) {
                Column(
                    Modifier.fillMaxSize().padding(32.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    IconTile(EarshotIcons.Heart, tint = MaterialTheme.colorScheme.primary, size = 72.dp)
                    Text(
                        "Tap the heart on a song to keep it here.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            } else {
                SongList(vm, query.orEmpty(), favouritesOnly = true)
            }
        }
    }
}

@Composable
private fun SongList(vm: MainViewModel, query: String, favouritesOnly: Boolean = false) {
    val sorted by vm.songs.collectAsStateWithLifecycle()
    val (order, songs) = sorted
    val player by vm.player.state.collectAsStateWithLifecycle()
    val notes by vm.allNotes.collectAsStateWithLifecycle()
    // The note that fits the search, for songs that fit only because of it.
    val inNotes = remember(songs, notes, query) {
        songs.filterNot { it.matches(query) }
            .mapNotNull { song -> notes[song.id]?.snippet(query)?.let { song.id to it } }
            .toMap()
    }
    val shown = remember(songs, query, favouritesOnly, inNotes) {
        songs.filter { (if (favouritesOnly) it.favourite else !it.isScoreOnly) && (it.matches(query) || it.id in inNotes) }
    }
    val selection = rememberSelection(query)

    if (selection.isOn) SelectionBar(vm, selection, shown, WindowInsets(0))
    else SortBar(
        summary = songCount(shown.size),
        order = order,
        options = SongSort.entries,
        label = SongSort::label,
        startsDescending = SongSort::startsDescending,
        onSort = vm::setSongSort,
    )
    // Favourites start with the play buttons.
    val above = if (favouritesOnly) 1 else 0
    LongList(
        Modifier.fillMaxSize(),
        state = rememberTopListState(order, query),
        letterAt = { shown.getOrNull(it - above)?.let { song -> LibraryViews.letterOf(song, order.by) } },
    ) {
        if (favouritesOnly && shown.isNotEmpty()) {
            item(key = "play") { PlayButtons(vm, shown, "Favourites", Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
        }
        itemsIndexed(shown, key = { _, t -> t.id }) { index, track ->
            TrackRow(
                track = track,
                isCurrent = player.mediaId == track.id.toString(),
                onClick = { vm.player.playTracks(shown, index, if (favouritesOnly) "Favourites" else "All songs") },
                onFavourite = { vm.toggleFavourite(track) },
                menu = songMenu(vm, track),
                note = inNotes[track.id],
                selection = selection,
            )
        }
    }
}

@Composable
private fun NewFilesBanner(count: Int, onReview: () -> Unit, onDismiss: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (count == 1) "1 new audio file on this phone" else "$count new audio files on this phone",
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onReview) {
                Text("Review", color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            IconButton(onClick = onDismiss) {
                Icon(
                    EarshotIcons.Close,
                    contentDescription = "Not now",
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
    }
}

@Composable
private fun EmptyLibrary(onScan: () -> Unit, onAddFiles: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Your library is empty", style = MaterialTheme.typography.titleLarge)
        Text(
            "Scan your phone and choose which folders to include, or pick individual files.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        MainButton("Scan for music", onScan, Modifier.fillMaxWidth(), EarshotIcons.Scan)
        QuietButton("Add files", onAddFiles, Modifier.fillMaxWidth(), EarshotIcons.File)
    }
}
