@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.varunvf.player.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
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
import io.github.varunvf.player.data.SongSort
import io.github.varunvf.player.data.Track

private enum class LibraryTab(val label: String, val searchHint: String) {
    Songs("Songs", "Search songs, artists, albums"),
    Albums("Albums", "Search albums"),
    Artists("Artists", "Search artists"),
    Folders("Folders", "Search folders"),
}

fun Track.matches(query: String): Boolean {
    val q = query.trim()
    return q.isEmpty() || listOfNotNull(title, artist, album).any { it.contains(q, ignoreCase = true) }
}

@Composable
fun LibraryScreen(
    vm: MainViewModel,
    bottomBar: @Composable () -> Unit,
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
    val addFiles = { pickFiles.launch(arrayOf("audio/*")) }

    Scaffold(
        topBar = {
            MainTopBar("Library", query, { query = it }, tab.searchHint) {
                OverflowMenu(listOf("Add files" to addFiles, "Scan for music" to onScan))
            }
        },
        bottomBar = bottomBar,
        snackbarHost = { MessageHost(vm) },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (vm.newFileCount > 0) {
                NewFilesBanner(vm.newFileCount, onReview = onScan, onDismiss = vm::dismissNewFiles)
            }
            if (tracks.isEmpty()) {
                EmptyLibrary(onScan = onScan, onAddFiles = addFiles)
                return@Column
            }
            ChipRow(LibraryTab.entries, tab, LibraryTab::label, { tab = it })
            tabStates.SaveableStateProvider(tab.name) {
                val wanted = query.orEmpty()
                when (tab) {
                    LibraryTab.Songs -> SongList(vm, wanted)
                    LibraryTab.Albums -> GroupList(vm, GroupKind.Albums, wanted) { onOpenGroup(GroupKind.Albums, it) }
                    LibraryTab.Artists -> GroupList(vm, GroupKind.Artists, wanted) { onOpenGroup(GroupKind.Artists, it) }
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
    val shown = remember(songs, query, favouritesOnly) {
        songs.filter { (!favouritesOnly || it.favourite) && it.matches(query) }
    }

    SortBar(
        summary = songCount(shown.size),
        order = order,
        options = SongSort.entries,
        label = SongSort::label,
        startsDescending = SongSort::startsDescending,
        onSort = vm::setSongSort,
    )
    LazyColumn(Modifier.fillMaxSize(), state = rememberTopListState(order, query)) {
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
