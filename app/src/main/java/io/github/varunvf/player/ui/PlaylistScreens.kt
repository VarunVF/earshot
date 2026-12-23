@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.varunvf.player.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.data.PlaylistTrack
import io.github.varunvf.player.data.formatDuration

/** The Playlists tab. */
@Composable
fun PlaylistList(
    vm: MainViewModel,
    query: String,
    onOpen: (Long) -> Unit,
    onOpenSmart: (Long) -> Unit,
    onNewSmart: () -> Unit,
) {
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val smart by vm.smartPlaylists.collectAsStateWithLifecycle()
    var naming by rememberSaveable { mutableStateOf(false) }
    // File managers disagree on the type of an M3U file, so allow any and check the contents.
    val pickM3u = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importPlaylist(uri)
    }
    val all = playlists ?: return
    val shown = remember(all, query) { all.filter { it.name.contains(query.trim(), ignoreCase = true) } }
    val shownSmart = remember(smart, query) {
        smart.orEmpty().filter { it.name.contains(query.trim(), ignoreCase = true) }
    }

    LazyColumn(Modifier.fillMaxSize()) {
        item(key = "actions") {
            FlowRow(
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(onClick = { naming = true }) { Text("New playlist") }
                OutlinedButton(onClick = onNewSmart) { Text("New smart playlist") }
                OutlinedButton(onClick = { pickM3u.launch(arrayOf("*/*")) }) { Text("Import M3U") }
            }
        }
        if (all.isEmpty() && smart?.isEmpty() == true) {
            item(key = "empty") {
                Text(
                    "No playlists yet. Make one here, or bring one over from another player as an M3U file. " +
                        "A smart playlist fills itself with the songs that fit your rules.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
        items(shownSmart, key = { "smart-${it.id}" }) { playlist ->
            ListItem(
                onClick = { onOpenSmart(playlist.id) },
                supportingContent = {
                    Text(
                        "${songCount(playlist.tracks.size)} · ${playlist.rules.describe()}",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingContent = { Icon(Icons.Filled.AutoAwesome, contentDescription = "Smart playlist") },
            ) { Text(playlist.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        items(shown, key = { it.id }) { playlist ->
            ListItem(
                onClick = { onOpen(playlist.id) },
                supportingContent = {
                    Text(
                        if (playlist.songCount == 0) "Empty"
                        else "${songCount(playlist.songCount)} · ${formatDuration(playlist.durationMs)}",
                    )
                },
                leadingContent = { Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null) },
            ) { Text(playlist.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }

    if (naming) {
        PlaylistNameDialog(
            title = "New playlist",
            confirm = "Create",
            taken = all.map { it.name },
            onConfirm = { vm.createPlaylist(it, onCreated = onOpen) },
            onDismiss = { naming = false },
        )
    }
}

@Composable
fun PlaylistScreen(
    vm: MainViewModel,
    playlistId: Long,
    onBack: () -> Unit,
    onOpenPlayer: () -> Unit,
    onAddSongs: () -> Unit,
    onStage: () -> Unit,
) {
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val saved by remember(playlistId) { vm.playlistTracks(playlistId) }.collectAsStateWithLifecycle(null)
    val player by vm.player.state.collectAsStateWithLifecycle()
    val name = playlists?.firstOrNull { it.id == playlistId }?.name.orEmpty()
    var renaming by rememberSaveable { mutableStateOf(false) }
    var notingEntry by rememberSaveable { mutableStateOf<Long?>(null) }
    var deleting by rememberSaveable { mutableStateOf(false) }

    // A local copy, so songs move under the finger before the new order is saved.
    var entries by remember { mutableStateOf<List<PlaylistTrack>?>(null) }
    val listState = rememberLazyListState()
    val reorder = remember(listState) {
        ReorderState(
            listState,
            onMove = { from, to ->
                entries = entries?.let { list ->
                    val target = list.indexOfFirst { it.entryId == to }
                    val moving = list.firstOrNull { it.entryId == from }
                    if (target < 0 || moving == null) list else (list - moving).toMutableList().apply { add(target, moving) }
                }
            },
            onDrop = { entries?.let { list -> vm.reorderPlaylist(list.map { it.entryId }) } },
        )
    }
    LaunchedEffect(saved, reorder.draggedKey) { if (reorder.draggedKey == null) entries = saved ?: entries }
    LaunchedEffect(reorder.draggedKey) { if (reorder.draggedKey != null) reorder.scrollNearEdges() }

    val exportM3u = rememberLauncherForActivityResult(
        // A plain type, so the system picker keeps the .m3u8 ending instead of adding its own.
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        if (uri != null) vm.exportPlaylist(name, entries.orEmpty().map { it.track }, uri)
    }

    val shown = entries
    val tracks = remember(shown) { shown.orEmpty().map { it.track } }

    fun moveBy(index: Int, step: Int): Boolean {
        val list = shown ?: return false
        val target = index + step
        if (target !in list.indices) return false
        val moved = list.toMutableList().apply { add(target, removeAt(index)) }
        entries = moved
        vm.reorderPlaylist(moved.map { it.entryId })
        return true
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { BackButton(onBack) },
                actions = {
                    OverflowMenu(
                        buildList {
                            add("Rename" to { renaming = true })
                            if (tracks.isNotEmpty()) {
                                add("Stage mode" to onStage)
                                addAll(queueMenu(vm, tracks, name))
                                add("Export as M3U" to { exportM3u.launch("${name.replace('/', '-')}.m3u8") })
                            }
                            add("Delete playlist" to { deleting = true })
                        },
                    )
                },
            )
        },
        bottomBar = { MiniPlayer(vm, onOpenPlayer) },
        snackbarHost = { MessageHost(vm) },
    ) { pad ->
        if (shown == null) return@Scaffold
        LazyColumn(Modifier.padding(pad).fillMaxSize(), state = listState) {
            item(key = "header") {
                Column(
                    Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        if (tracks.isEmpty()) "No songs yet"
                        else "${songCount(tracks.size)} · ${formatDuration(tracks.sumOf { it.durationMs })}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (tracks.isNotEmpty()) PlayButtons(vm, tracks, name)
                    OutlinedButton(onClick = onAddSongs) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text("Add songs", Modifier.padding(start = 8.dp))
                    }
                }
            }
            itemsIndexed(shown, key = { _, e -> e.entryId }) { index, entry ->
                val dragged = reorder.draggedKey == entry.entryId
                TrackRow(
                    track = entry.track,
                    isCurrent = player.mediaId == entry.track.id.toString(),
                    note = entry.stageNote,
                    onClick = { vm.player.playTracks(tracks, index, name) },
                    onFavourite = { vm.toggleFavourite(entry.track) },
                    menu = songMenu(
                        vm,
                        entry.track,
                        "On stage" to { notingEntry = entry.entryId },
                        "Remove from playlist" to { vm.removeFromPlaylist(entry.entryId) },
                    ),
                    modifier = Modifier
                        .then(if (dragged) Modifier else Modifier.animateItem())
                        .zIndex(if (dragged) 1f else 0f)
                        .graphicsLayer {
                            translationY = if (dragged) reorder.draggedOffset() else 0f
                            shadowElevation = if (dragged) 8.dp.toPx() else 0f
                        }
                        .semantics {
                            customActions = listOf(
                                CustomAccessibilityAction("Move up") { moveBy(index, -1) },
                                CustomAccessibilityAction("Move down") { moveBy(index, 1) },
                            )
                        },
                    dragHandle = {
                        Icon(
                            Icons.Filled.DragHandle,
                            contentDescription = "Drag to reorder",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .pointerInput(entry.entryId) {
                                    detectDragGestures(
                                        onDragStart = { reorder.start(entry.entryId) },
                                        onDrag = { change, amount ->
                                            change.consume()
                                            reorder.dragBy(amount.y)
                                        },
                                        onDragEnd = reorder::end,
                                        onDragCancel = reorder::end,
                                    )
                                }
                                .padding(end = 12.dp, top = 12.dp, bottom = 12.dp),
                        )
                    },
                )
            }
        }
    }

    shown?.firstOrNull { it.entryId == notingEntry }?.let { entry ->
        StageOptionsDialog(entry, onSave = { note, options -> vm.setStageOptions(entry.entryId, note, options) }, onDismiss = { notingEntry = null })
    }
    if (renaming) {
        PlaylistNameDialog(
            title = "Rename playlist",
            confirm = "Rename",
            initial = name,
            taken = playlists.orEmpty().filter { it.id != playlistId }.map { it.name },
            onConfirm = { vm.renamePlaylist(playlistId, it) },
            onDismiss = { renaming = false },
        )
    }
    if (deleting) {
        ConfirmDialog(
            title = "Delete “$name”?",
            text = "The songs stay in your library.",
            confirm = "Delete",
            onConfirm = {
                vm.deletePlaylist(playlistId)
                onBack()
            },
            onDismiss = { deleting = false },
        )
    }
}

/** Ticks songs from the library to add to a playlist. */
@Composable
fun AddSongsScreen(vm: MainViewModel, playlistId: Long, onBack: () -> Unit) {
    val sorted by vm.songs.collectAsStateWithLifecycle()
    val songs = sorted.items
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val current by remember(playlistId) { vm.playlistTracks(playlistId) }.collectAsStateWithLifecycle(emptyList())
    val name = playlists?.firstOrNull { it.id == playlistId }?.name.orEmpty()
    var query by rememberSaveable { mutableStateOf("") }
    var ticked by rememberSaveable { mutableStateOf(listOf<Long>()) }
    val present = remember(current) { current.mapTo(HashSet()) { it.track.id } }
    val shown = remember(songs, query) { songs.filter { it.matches(query) } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Add to $name", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { BackButton(onBack) },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Button(
                    onClick = {
                        // In the order they were ticked.
                        val byId = songs.associateBy { it.id }
                        vm.addToPlaylist(playlistId, name, ticked.mapNotNull { byId[it] })
                        onBack()
                    },
                    enabled = ticked.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
                ) { Text(if (ticked.isEmpty()) "Tick songs to add" else "Add ${songCount(ticked.size)}") }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search songs, artists, albums") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            LazyColumn(Modifier.fillMaxSize(), state = rememberTopListState(query)) {
                items(shown, key = { it.id }) { track ->
                    val already = track.id in present
                    ListItem(
                        checked = already || track.id in ticked,
                        onCheckedChange = { on -> ticked = if (on) ticked + track.id else ticked - track.id },
                        enabled = !already,
                        supportingContent = {
                            Text(
                                listOfNotNull("Already added".takeIf { already }, track.artist, track.album).joinToString(" · "),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        trailingContent = {
                            Checkbox(checked = already || track.id in ticked, onCheckedChange = null, enabled = !already)
                        },
                    ) { Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
        }
    }
}

/** Asks which playlist to add songs to, when something has set [MainViewModel.addingToPlaylist]. */
@Composable
fun AddToPlaylistDialog(vm: MainViewModel) {
    val tracks = vm.addingToPlaylist ?: return
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    var naming by remember { mutableStateOf(false) }
    val all = playlists ?: return

    if (naming || all.isEmpty()) {
        PlaylistNameDialog(
            title = "New playlist",
            confirm = "Create and add",
            taken = all.map { it.name },
            onConfirm = { vm.createPlaylist(it, tracks) },
            onDismiss = { vm.addingToPlaylist = null },
        )
        return
    }
    AlertDialog(
        onDismissRequest = { vm.addingToPlaylist = null },
        title = { Text(if (tracks.size == 1) "Add to playlist" else "Add ${songCount(tracks.size)} to playlist") },
        text = {
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                item(key = "new") {
                    TextButton(onClick = { naming = true }) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text("New playlist", Modifier.padding(start = 8.dp))
                    }
                }
                items(all, key = { it.id }) { playlist ->
                    TextButton(
                        onClick = {
                            vm.addToPlaylist(playlist.id, playlist.name, tracks)
                            vm.addingToPlaylist = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                playlist.name,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            Text("${playlist.songCount}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { vm.addingToPlaylist = null }) { Text("Cancel") } },
    )
}

/** Says which songs of an imported playlist aren't in the library. */
@Composable
fun ImportedPlaylistDialog(vm: MainViewModel) {
    val result = vm.importedPlaylist ?: return
    val total = result.matched + result.notFound.size
    AlertDialog(
        onDismissRequest = { vm.importedPlaylist = null },
        title = { Text(if (result.playlistId == null) "Nothing to import" else "Imported ${result.name}") },
        text = {
            LazyColumn(
                Modifier.heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                item {
                    Text(
                        if (result.playlistId == null) {
                            "None of the ${songCount(total)} in ${result.name} are in your library. " +
                                "Scan for them first, then import the playlist again."
                        } else {
                            "Found ${result.matched} of ${songCount(total)}. These aren't in your library:"
                        },
                    )
                }
                if (result.playlistId != null) {
                    items(result.notFound) { Text("• $it", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { vm.importedPlaylist = null }) { Text("OK") } },
    )
}

@Composable
private fun PlaylistNameDialog(
    title: String,
    confirm: String,
    taken: List<String>,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    initial: String = "",
) {
    var name by rememberSaveable { mutableStateOf(initial) }
    val inUse = taken.any { it.equals(name.trim(), ignoreCase = true) }
    val valid = name.isNotBlank() && !inUse
    val focus = remember { FocusRequester() }
    val submit = {
        if (valid) {
            onDismiss()
            onConfirm(name.trim())
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Name") },
                singleLine = true,
                isError = inUse,
                supportingText = if (inUse) ({ Text("You already have a playlist with this name") }) else null,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier.focusRequester(focus),
            )
        },
        confirmButton = { TextButton(onClick = submit, enabled = valid) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
