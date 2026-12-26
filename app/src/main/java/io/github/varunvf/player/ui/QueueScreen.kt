@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.varunvf.player.ui

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.playback.PlayerConnection

/** One place in the queue. The same song can be in it more than once, so [key] tells them apart. */
private data class QueueRow(val key: Long, val trackId: Long)

/** What's playing next, and other queues to go back to. */
@Composable
fun QueueScreen(vm: MainViewModel, onBack: () -> Unit) {
    val ids by vm.player.queue.collectAsStateWithLifecycle()
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    val player by vm.player.state.collectAsStateWithLifecycle()
    val queues by vm.queues.collectAsStateWithLifecycle()
    val file by vm.player.queuedFile.collectAsStateWithLifecycle()
    val byId = remember(tracks) { tracks.associateBy { it.id } }

    // A local copy, so songs move under the finger before the player hears about it.
    var rows by remember { mutableStateOf(emptyList<QueueRow>()) }
    var dragStart by remember { mutableStateOf<Int?>(null) }
    val list = rememberLazyListState()
    val reorder = remember(list) {
        ReorderState(
            list,
            onMove = { from, to ->
                val target = rows.indexOfFirst { it.key == to }
                val moving = rows.firstOrNull { it.key == from }
                if (target >= 0 && moving != null) rows = (rows - moving).toMutableList().apply { add(target, moving) }
            },
            onDrop = {},
        )
    }
    LaunchedEffect(ids) {
        if (rows.map { it.trackId } != ids) {
            val seen = HashMap<Long, Int>()
            rows = ids.map { id ->
                val copy = seen.merge(id, 1, Int::plus)!!
                QueueRow(key = id * MAX_COPIES + copy, trackId = id)
            }
        }
    }
    LaunchedEffect(reorder.draggedKey) { if (reorder.draggedKey != null) reorder.scrollNearEdges() }
    LaunchedEffect(Unit) { if (player.index > 3) list.scrollToItem(player.index) }

    fun endDrag() {
        val key = reorder.draggedKey
        val from = dragStart
        reorder.end()
        dragStart = null
        val to = rows.indexOfFirst { it.key == key }
        if (from != null && to >= 0 && to != from) vm.player.moveInQueue(from, to)
    }

    // A file from outside plays by itself, and the last queue waits with the others.
    val onlyFile = ids == listOf(PlayerConnection.OUTSIDE_ID)
    // There's nothing to go back to in a queue that was emptied.
    val others = (if (onlyFile) queues else queues.drop(1)).filter { it.songCount > 0 }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(queues.firstOrNull()?.name?.takeIf { !onlyFile } ?: "Queue", maxLines = 1) },
                navigationIcon = { BackButton(onBack) },
                actions = {
                    val songs = ids.mapNotNull(byId::get)
                    if (songs.isNotEmpty()) {
                        OverflowMenu(listOf("Save as playlist" to { vm.addingToPlaylist = songs }))
                    }
                },
            )
        },
        snackbarHost = { MessageHost(vm) },
    ) { pad ->
        LongList(Modifier.padding(pad).fillMaxSize(), state = list) {
            item(key = "about") {
                Text(
                    songCount(rows.size) + if (player.shuffle) ". Shuffle is on, so they play in a random order" else "",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            itemsIndexed(rows, key = { _, row -> row.key }) { index, row ->
                file?.takeIf { row.trackId == PlayerConnection.OUTSIDE_ID }?.let {
                    ListItem(
                        onClick = { vm.player.skipTo(index) },
                        supportingContent = { Text("Not in your library") },
                        leadingContent = { CoverArt(it, size = 48.dp) },
                    ) { Text(it.title, maxLines = 1) }
                }
                val track = byId[row.trackId] ?: return@itemsIndexed
                val dragged = reorder.draggedKey == row.key
                TrackRow(
                    track = track,
                    isCurrent = index == player.index,
                    onClick = { vm.player.skipTo(index) },
                    onFavourite = { vm.toggleFavourite(track) },
                    menu = listOf(
                        "Remove from queue" to { vm.player.removeFromQueue(index) },
                        "Add to playlist" to { vm.addingToPlaylist = listOf(track) },
                        "Song info" to { vm.openingInfo = track.id },
                    ),
                    modifier = Modifier
                        .then(if (dragged) Modifier else Modifier.animateItem())
                        .zIndex(if (dragged) 1f else 0f)
                        .graphicsLayer { translationY = if (dragged) reorder.draggedOffset() else 0f }
                        .semantics {
                            customActions = listOf(
                                CustomAccessibilityAction("Move up") {
                                    (index > 0).also { if (it) vm.player.moveInQueue(index, index - 1) }
                                },
                                CustomAccessibilityAction("Move down") {
                                    (index < rows.lastIndex).also { if (it) vm.player.moveInQueue(index, index + 1) }
                                },
                            )
                        },
                    dragHandle = {
                        Icon(
                            Icons.Filled.DragHandle,
                            contentDescription = "Drag to reorder",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .pointerInput(row.key) {
                                    detectDragGestures(
                                        onDragStart = {
                                            dragStart = rows.indexOfFirst { it.key == row.key }
                                            reorder.start(row.key)
                                        },
                                        onDrag = { change, amount ->
                                            change.consume()
                                            reorder.dragBy(amount.y)
                                        },
                                        onDragEnd = ::endDrag,
                                        onDragCancel = ::endDrag,
                                    )
                                }
                                .padding(end = 12.dp, top = 12.dp, bottom = 12.dp),
                        )
                    },
                )
            }
            if (others.isNotEmpty()) {
                item(key = "others") {
                    Text(
                        "Other queues",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 4.dp),
                    )
                }
                items(others, key = { "queue-${it.id}" }) { queue ->
                    ListItem(
                        onClick = { vm.player.switchQueue(queue.id) },
                        supportingContent = { Text("${songCount(queue.songCount)}. Tap to go back to it") },
                        leadingContent = { Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null) },
                        trailingContent = {
                            OverflowMenu(
                                listOf("Delete" to { vm.deleteQueue(queue.id) }),
                                description = "Options for ${queue.name}",
                            )
                        },
                    ) { Text(queue.name, maxLines = 1) }
                }
            }
        }
    }
}

private const val MAX_COPIES = 100_000L
