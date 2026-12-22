@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.varunvf.player.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.data.SortOrder
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.data.formatDuration

@Composable
fun BackButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
    }
}

/**
 * A scroll position that goes back to the top when the order or filter changes. Otherwise a
 * list follows the row that was at the top, wherever the new order puts it.
 */
@Composable
fun rememberTopListState(vararg resetOn: Any?): LazyListState = key(resetOn.asList()) { rememberLazyListState() }

/** Shows the app's short messages, such as "Added 3 songs", on whichever screen is open. */
@Composable
fun MessageHost(vm: MainViewModel) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm.message) {
        vm.message?.let {
            snackbar.showSnackbar(it)
            vm.message = null
        }
    }
    SnackbarHost(snackbar)
}

/** A three-dot menu. [items] pairs each label with what it does. */
@Composable
fun OverflowMenu(items: List<Pair<String, () -> Unit>>, description: String = "More options") {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Filled.MoreVert, contentDescription = description) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for ((label, action) in items) {
                DropdownMenuItem(text = { Text(label) }, onClick = { open = false; action() })
            }
        }
    }
}

@Composable
fun TrackRow(
    track: Track,
    isCurrent: Boolean,
    onClick: () -> Unit,
    onFavourite: () -> Unit,
    menu: List<Pair<String, () -> Unit>>,
    modifier: Modifier = Modifier,
    showArtist: Boolean = true,
    dragHandle: (@Composable () -> Unit)? = null,
    note: String? = null,
) {
    ListItem(
        onClick = onClick,
        modifier = modifier,
        supportingContent = {
            Column {
                Text(
                    listOfNotNull(
                        "File not found".takeIf { track.isMissing },
                        track.artist.takeIf { showArtist },
                        formatDuration(track.durationMs),
                    ).joinToString(" · "),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (note != null) {
                    Text(note, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.secondary)
                }
            }
        },
        leadingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                dragHandle?.invoke()
                CoverArt(track, size = 44.dp)
            }
        },
        trailingContent = {
            Row {
                FavouriteButton(track, onFavourite)
                OverflowMenu(menu, description = "Options for ${track.title}")
            }
        },
    ) {
        Text(
            track.title,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** What every list offers for a song, with anything else a list adds. */
fun songMenu(vm: MainViewModel, track: Track, vararg extra: Pair<String, () -> Unit>): List<Pair<String, () -> Unit>> =
    listOf<Pair<String, () -> Unit>>(
        "Play next" to { vm.enqueue(listOf(track), next = true) },
        "Add to queue" to { vm.enqueue(listOf(track), next = false) },
        "Add to playlist" to { vm.addingToPlaylist = listOf(track) },
    ) + extra + ("Song info" to { vm.openingInfo = track.id })

/** What to do with a whole list of songs called [name], besides playing it now. */
fun queueMenu(vm: MainViewModel, tracks: List<Track>, name: String): List<Pair<String, () -> Unit>> = listOf(
    "Play in a new queue" to { vm.player.playTracks(tracks, 0, name, asNew = true) },
    "Add all to queue" to { vm.enqueue(tracks, next = false) },
)

fun listMenu(vm: MainViewModel, tracks: List<Track>, name: String): List<Pair<String, () -> Unit>> =
    queueMenu(vm, tracks, name) + ("Add all to playlist" to { vm.addingToPlaylist = tracks })

@Composable
fun FavouriteButton(track: Track, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(
            if (track.favourite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
            contentDescription = if (track.favourite) "Remove from favourites" else "Add to favourites",
            tint = if (track.favourite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** How many there are on the left, how they're sorted on the right. */
@Composable
fun <S : Enum<S>> SortBar(
    summary: String,
    order: SortOrder<S>,
    options: List<S>,
    label: (S) -> String,
    startsDescending: (S) -> Boolean,
    onSort: (SortOrder<S>) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            summary,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Box {
            TextButton(onClick = { open = true }) {
                Text("Sort: ${label(order.by)}")
                Spacer(Modifier.width(4.dp))
                DirectionIcon(order.descending)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                for (option in options) {
                    val selected = option == order.by
                    DropdownMenuItem(
                        text = { Text(label(option)) },
                        trailingIcon = { if (selected) DirectionIcon(order.descending) },
                        onClick = {
                            open = false
                            // Choosing the current order again turns it round.
                            onSort(
                                if (selected) order.copy(descending = !order.descending)
                                else SortOrder(option, startsDescending(option)),
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun DirectionIcon(descending: Boolean) {
    Icon(
        if (descending) Icons.Filled.ArrowDownward else Icons.Filled.ArrowUpward,
        contentDescription = if (descending) "Descending" else "Ascending",
        modifier = Modifier.size(18.dp),
    )
}

@Composable
fun PlayButtons(vm: MainViewModel, tracks: List<Track>, name: String, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { vm.player.playTracks(tracks, 0, name) }, enabled = tracks.isNotEmpty()) {
            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Play")
        }
        OutlinedButton(onClick = { vm.player.shuffleTracks(tracks, name) }, enabled = tracks.isNotEmpty()) {
            Icon(Icons.Filled.Shuffle, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Shuffle")
        }
    }
}

/** Shows what's playing at the bottom of a screen, once something is. */
@Composable
fun MiniPlayer(vm: MainViewModel, onOpenPlayer: () -> Unit) {
    val state by vm.player.state.collectAsStateWithLifecycle()
    val track by vm.currentTrack.collectAsStateWithLifecycle()
    if (state.mediaId == null) return
    Surface(tonalElevation = 3.dp, modifier = Modifier.clickable(onClick = onOpenPlayer)) {
        Row(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CoverArt(track, size = 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(state.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                state.artist?.let {
                    Text(
                        it,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            IconButton(onClick = vm.player::togglePlay) {
                Icon(
                    if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = if (state.isPlaying) "Pause" else "Play",
                )
            }
            IconButton(onClick = vm.player::next) { Icon(Icons.Filled.SkipNext, contentDescription = "Next song") }
        }
    }
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = { onDismiss(); onConfirm() }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
