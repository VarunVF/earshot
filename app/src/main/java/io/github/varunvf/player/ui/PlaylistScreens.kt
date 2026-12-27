@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.varunvf.player.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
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
import io.github.varunvf.player.data.LibraryViews
import io.github.varunvf.player.data.PlaylistTrack
import io.github.varunvf.player.data.ReadyMade
import io.github.varunvf.player.data.Track

/** Playlists that fill themselves, then the user's own. */
@Composable
fun PlaylistsScreen(
    vm: MainViewModel,
    bottomBar: @Composable () -> Unit,
    onOpen: (Long) -> Unit,
    onOpenFavourites: () -> Unit,
    onOpenSmart: (Long) -> Unit,
    onNewSmart: () -> Unit,
) {
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val smart by vm.smartPlaylists.collectAsStateWithLifecycle()
    val readyMade by vm.readyMadePlaylists.collectAsStateWithLifecycle()
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    val byId = remember(tracks) { tracks.associateBy { it.id } }
    var naming by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf<String?>(null) }
    // File managers disagree on the type of an M3U file, so allow any and check the contents.
    val pickM3u = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importPlaylist(uri)
    }
    val all = playlists.orEmpty()
    fun fits(name: String) = name.contains(query.orEmpty().trim(), ignoreCase = true)

    Scaffold(
        topBar = {
            MainTopBar("Playlists", query, { query = it }, "Search playlists") {
                OverflowMenu(
                    listOf(
                        "New playlist" to { naming = true },
                        "New smart playlist" to onNewSmart,
                        "Import M3U" to { pickM3u.launch(arrayOf("*/*")) },
                    ),
                    description = "Add a playlist",
                    icon = EarshotIcons.Plus,
                )
            }
        },
        bottomBar = bottomBar,
        snackbarHost = { MessageHost(vm) },
    ) { pad ->
        if (playlists == null || smart == null || readyMade == null) return@Scaffold
        LazyColumn(Modifier.padding(pad).fillMaxSize()) {
            item(key = "automatic") { SectionLabel("Built automatically", Modifier.padding(top = 0.dp)) }
            if (fits("Favourites")) {
                item(key = "favourites") {
                    PlaylistRow("Favourites", songCount(tracks.count { it.favourite }), onOpenFavourites) {
                        IconTile(EarshotIcons.HeartFilled, tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            items(readyMade.orEmpty().filter { fits(it.name) }, key = { "ready-${it.id}" }) { playlist ->
                val kind = ReadyMade.withId(playlist.id)
                val about = if (kind == ReadyMade.HasNotes) songCount(playlist.tracks.size) else kind?.about.orEmpty()
                PlaylistRow(playlist.name, about, { onOpenSmart(playlist.id) }) {
                    IconTile(
                        when (kind) {
                            ReadyMade.MostPlayed -> EarshotIcons.Star
                            ReadyMade.RecentlyAdded -> EarshotIcons.Added
                            ReadyMade.NotHeardLately -> EarshotIcons.Clock
                            else -> EarshotIcons.Note
                        },
                    )
                }
            }
            items(smart.orEmpty().filter { fits(it.name) }, key = { "smart-${it.id}" }) { playlist ->
                PlaylistRow(
                    playlist.name,
                    "${songCount(playlist.tracks.size)} · ${playlist.rules.describe()}",
                    { onOpenSmart(playlist.id) },
                ) { IconTile(EarshotIcons.Smart) }
            }
            item(key = "yours") { SectionLabel("Yours") }
            if (all.isEmpty()) {
                item(key = "empty") {
                    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(
                            "Make a playlist of your own, or bring one over from another player as an M3U file.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        QuietButton("New playlist", { naming = true }, icon = EarshotIcons.Plus)
                    }
                }
            }
            items(all.filter { fits(it.name) }, key = { it.id }) { playlist ->
                PlaylistRow(
                    playlist.name,
                    if (playlist.songCount == 0) "Empty"
                    else "${songCount(playlist.songCount)} · ${formatListening(playlist.durationMs)}",
                    { onOpen(playlist.id) },
                ) {
                    val first = playlist.firstTrackId?.let(byId::get)
                    if (first == null) IconTile(EarshotIcons.Playlists) else CoverArt(first, size = 52.dp)
                }
            }
        }
    }

    if (naming) {
        NameDialog(
            title = "New playlist",
            confirm = "Create",
            taken = all.map { it.name },
            onConfirm = { vm.createPlaylist(it, onCreated = onOpen) },
            onDismiss = { naming = false },
        )
    }
}

@Composable
private fun PlaylistRow(name: String, about: String, onClick: () -> Unit, picture: @Composable () -> Unit) {
    ListItem(
        onClick = onClick,
        supportingContent = { Text(about, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingContent = picture,
    ) { Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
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
    val selection = rememberSelection()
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
    var lastSaved by remember { mutableStateOf<List<PlaylistTrack>?>(null) }
    LaunchedEffect(saved, reorder.draggedKey) {
        // Right after a move, the order from before it is still there for a moment.
        if (reorder.draggedKey != null || saved == null || saved === lastSaved) return@LaunchedEffect
        lastSaved = saved
        entries = saved
    }
    LaunchedEffect(reorder.draggedKey) { if (reorder.draggedKey != null) reorder.scrollNearEdges() }

    val exportM3u = rememberLauncherForActivityResult(
        // A plain type, so the system picker keeps the .m3u8 ending instead of adding its own.
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        if (uri != null) vm.exportPlaylist(playlistId, uri)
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
            if (selection.isOn) {
                val remove = { picked: List<Track> ->
                    val ids = picked.map { it.id }
                    vm.removeFromPlaylist(*shown.orEmpty().filter { it.track.id in ids }.map { it.entryId }.toLongArray())
                }
                SelectionBar(vm, selection, tracks, extra = listOf("Remove from playlist" to remove))
                return@Scaffold
            }
            TopAppBar(
                title = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { BackButton(onBack) },
                actions = {
                    OverflowMenu(
                        buildList {
                            add("Rename" to { renaming = true })
                            if (tracks.isNotEmpty()) {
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
        LongList(Modifier.padding(pad).fillMaxSize(), state = listState) {
            item(key = "header") {
                Column(
                    Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        if (tracks.isEmpty()) "No songs yet"
                        else "${songCount(tracks.size)} · ${formatListening(tracks.sumOf { it.durationMs })}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (tracks.isNotEmpty()) PlayButtons(vm, tracks, name)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (tracks.isNotEmpty()) QuietButton("Stage mode", onStage, Modifier.weight(1f), EarshotIcons.Stage)
                        QuietButton("Add songs", onAddSongs, Modifier.weight(1f), EarshotIcons.Plus)
                    }
                }
            }
            itemsIndexed(shown, key = { _, e -> e.entryId }) { index, entry ->
                val dragged = reorder.draggedKey == entry.entryId
                TrackRow(
                    track = entry.track,
                    isCurrent = player.mediaId == entry.track.id.toString(),
                    selection = selection,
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
        StageOptionsDialog(entry, onSave = { vm.setStageOptions(entry.entryId, it) }, onDismiss = { notingEntry = null })
    }
    if (renaming) {
        NameDialog(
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
    val songs = remember(sorted) { sorted.items.filterNot { it.isScoreOnly } }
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
            LongList(
                Modifier.fillMaxSize(),
                state = rememberTopListState(query),
                letterAt = { shown.getOrNull(it)?.let { song -> LibraryViews.letterOf(song, sorted.order.by) } },
            ) {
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
    var naming by rememberSaveable { mutableStateOf(false) }
    val tracks = vm.addingToPlaylist
    LaunchedEffect(tracks == null) { if (tracks == null) naming = false }
    if (tracks == null) return
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val all = playlists ?: return

    if (naming || all.isEmpty()) {
        NameDialog(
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
fun NameDialog(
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
