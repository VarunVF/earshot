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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.data.GroupKind
import io.github.varunvf.player.data.SongSort
import io.github.varunvf.player.data.Track

private enum class LibraryTab(val label: String, val searchHint: String) {
    Songs("Songs", "Search songs, artists, albums"),
    Playlists("Playlists", "Search playlists"),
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
    onOpenPlayer: () -> Unit,
    onOpenSettings: () -> Unit,
    onScan: () -> Unit,
    onOpenGroup: (GroupKind, String) -> Unit,
    onOpenPlaylist: (Long) -> Unit,
    onOpenSmartPlaylist: (Long) -> Unit,
    onNewSmartPlaylist: () -> Unit,
) {
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(LibraryTab.Songs) }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    val tabStates = rememberSaveableStateHolder()
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.addFiles(uris)
    }
    val addFiles = { pickFiles.launch(arrayOf("audio/*")) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (searching) {
                        TextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = { Text(tab.searchHint) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        Text("Library")
                    }
                },
                actions = {
                    IconButton(onClick = {
                        searching = !searching
                        if (!searching) query = ""
                    }) {
                        Icon(
                            if (searching) Icons.Filled.Close else Icons.Filled.Search,
                            contentDescription = if (searching) "Close search" else "Search",
                        )
                    }
                    OverflowMenu(
                        listOf(
                            "Add files" to addFiles,
                            "Scan for music" to onScan,
                            "Settings" to onOpenSettings,
                        ),
                    )
                },
            )
        },
        bottomBar = { MiniPlayer(vm, onOpenPlayer) },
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
            PrimaryScrollableTabRow(selectedTabIndex = tab.ordinal, edgePadding = 8.dp) {
                for (t in LibraryTab.entries) {
                    Tab(
                        selected = t == tab,
                        onClick = { tab = t },
                        text = { Text(t.label) },
                        unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            tabStates.SaveableStateProvider(tab.name) {
                when (tab) {
                    LibraryTab.Songs -> SongList(vm, query)
                    LibraryTab.Playlists -> PlaylistList(vm, query, onOpenPlaylist, onOpenSmartPlaylist, onNewSmartPlaylist)
                    LibraryTab.Albums -> GroupList(vm, GroupKind.Albums, query) { onOpenGroup(GroupKind.Albums, it) }
                    LibraryTab.Artists -> GroupList(vm, GroupKind.Artists, query) { onOpenGroup(GroupKind.Artists, it) }
                    LibraryTab.Folders -> GroupList(vm, GroupKind.Folders, query) { onOpenGroup(GroupKind.Folders, it) }
                }
            }
        }
    }
}

@Composable
private fun SongList(vm: MainViewModel, query: String) {
    val sorted by vm.songs.collectAsStateWithLifecycle()
    val (order, songs) = sorted
    val player by vm.player.state.collectAsStateWithLifecycle()
    var favouritesOnly by rememberSaveable { mutableStateOf(false) }
    val shown = remember(songs, query, favouritesOnly) {
        songs.filter { (!favouritesOnly || it.favourite) && it.matches(query) }
    }

    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(selected = !favouritesOnly, onClick = { favouritesOnly = false }, label = { Text("All songs") })
        FilterChip(selected = favouritesOnly, onClick = { favouritesOnly = true }, label = { Text("Favourites") })
    }
    SortBar(
        summary = songCount(shown.size),
        order = order,
        options = SongSort.entries,
        label = SongSort::label,
        startsDescending = SongSort::startsDescending,
        onSort = vm::setSongSort,
    )
    LazyColumn(Modifier.fillMaxSize(), state = rememberTopListState(order, query, favouritesOnly)) {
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
    Surface(color = MaterialTheme.colorScheme.primaryContainer) {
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
                    Icons.Filled.Close,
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
        Button(onClick = onScan) { Text("Scan for music") }
        OutlinedButton(onClick = onAddFiles) { Text("Add files") }
    }
}
