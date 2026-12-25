@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.varunvf.player.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.data.CoverLoader.CoverSize
import io.github.varunvf.player.data.GroupKind
import io.github.varunvf.player.data.GroupSort
import io.github.varunvf.player.data.LibraryViews
import io.github.varunvf.player.data.TrackGroup

/** The Albums, Artists, Genres or Folders tab. */
@Composable
fun GroupList(vm: MainViewModel, kind: GroupKind, query: String, onOpen: (String) -> Unit) {
    val sorted by vm.groups(kind).collectAsStateWithLifecycle()
    val (order, groups) = sorted
    val shown = remember(groups, query) {
        groups.filter { g -> listOfNotNull(g.title, g.subtitle).any { it.contains(query.trim(), ignoreCase = true) } }
    }
    val noun = when (kind) {
        GroupKind.Albums -> "album"
        GroupKind.Artists -> "artist"
        GroupKind.Genres -> "genre"
        GroupKind.Folders -> "folder"
    }
    Column(Modifier.fillMaxSize()) {
        SortBar(
            summary = "${shown.size} $noun${if (shown.size == 1) "" else "s"}",
            order = order,
            options = kind.sorts,
            label = GroupSort::label,
            startsDescending = GroupSort::startsDescending,
            onSort = { vm.setGroupSort(kind, it) },
        )
        LongList(
            Modifier.fillMaxSize(),
            state = rememberTopListState(order, query),
            letterAt = { shown.getOrNull(it)?.let { group -> LibraryViews.letterOf(group, order.by) } },
        ) {
            items(shown, key = { it.key }) { group ->
                ListItem(
                    onClick = { onOpen(group.key) },
                    supportingContent = {
                        Text(
                            listOfNotNull(group.subtitle, group.year?.toString(), songCount(group.tracks.size)).joinToString(" · "),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingContent = {
                        when (kind) {
                            GroupKind.Albums -> CoverArt(group.tracks.first(), size = 52.dp)
                            GroupKind.Artists -> IconTile(EarshotIcons.Artist)
                            GroupKind.Genres -> IconTile(EarshotIcons.Genre)
                            GroupKind.Folders -> IconTile(EarshotIcons.Folder)
                        }
                    },
                ) { Text(group.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

/** The songs in one album, artist, genre or folder. */
@Composable
fun GroupScreen(vm: MainViewModel, kind: GroupKind, key: String, onBack: () -> Unit, onOpenPlayer: () -> Unit) {
    val sorted by vm.groups(kind).collectAsStateWithLifecycle()
    val player by vm.player.state.collectAsStateWithLifecycle()
    // Null while loading, or if its last song has just left the library.
    val group: TrackGroup? = remember(sorted, key) { sorted.items.firstOrNull { it.key == key } }
    val tracks = group?.tracks.orEmpty()
    val selection = rememberSelection()

    Scaffold(
        topBar = {
            if (selection.isOn) {
                SelectionBar(vm, selection, tracks)
                return@Scaffold
            }
            TopAppBar(
                title = { Text(group?.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { BackButton(onBack) },
                actions = {
                    if (tracks.isNotEmpty()) {
                        OverflowMenu(listMenu(vm, tracks, group?.title.orEmpty()))
                    }
                },
            )
        },
        bottomBar = { MiniPlayer(vm, onOpenPlayer) },
        snackbarHost = { MessageHost(vm) },
    ) { pad ->
        if (group == null) {
            if (sorted.items.isNotEmpty()) {
                Text("No songs here now", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(pad).padding(16.dp))
            }
            return@Scaffold
        }
        LongList(Modifier.padding(pad).fillMaxSize()) {
            item(key = "header") {
                Column(
                    Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (kind == GroupKind.Albums) {
                        CoverArt(
                            tracks.first(),
                            size = 200.dp,
                            corner = 20.dp,
                            resolution = CoverSize.Full,
                            modifier = Modifier.align(Alignment.CenterHorizontally),
                        )
                    }
                    Text(
                        listOfNotNull(
                            group.subtitle,
                            group.year?.toString(),
                            songCount(tracks.size),
                            formatListening(group.durationMs),
                        ).joinToString(" · "),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    PlayButtons(vm, tracks, group.title)
                }
            }
            itemsIndexed(tracks, key = { _, t -> t.id }) { index, track ->
                TrackRow(
                    track = track,
                    isCurrent = player.mediaId == track.id.toString(),
                    onClick = { vm.player.playTracks(tracks, index, group.title) },
                    onFavourite = { vm.toggleFavourite(track) },
                    menu = songMenu(vm, track),
                    showArtist = kind != GroupKind.Artists,
                    selection = selection,
                )
            }
        }
    }
}
