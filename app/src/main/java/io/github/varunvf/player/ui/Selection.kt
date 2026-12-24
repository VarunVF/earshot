@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.varunvf.player.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import io.github.varunvf.player.data.Track

/** The songs ticked in a list, after a long press on one of them. */
class Selection(ids: Set<Long> = emptySet()) {
    var ids by mutableStateOf(ids)
        private set

    val isOn: Boolean get() = ids.isNotEmpty()

    fun toggle(track: Track) {
        ids = if (track.id in ids) ids - track.id else ids + track.id
    }

    fun pickAll(tracks: List<Track>) {
        ids = tracks.mapTo(HashSet()) { it.id }
    }

    fun clear() {
        ids = emptySet()
    }

    companion object {
        val saver = Saver<Selection, LongArray>(save = { it.ids.toLongArray() }, restore = { Selection(it.toSet()) })
    }
}

/** Forgets the ticks when [resetOn] changes. Back unticks everything before it leaves the screen. */
@Composable
fun rememberSelection(vararg resetOn: Any?): Selection {
    val selection = rememberSaveable(*resetOn, saver = Selection.saver) { Selection() }
    BackHandler(enabled = selection.isOn) { selection.clear() }
    return selection
}

/** Takes the place of a bar over a list while songs in it are ticked. [extra] is what else the list can do with them. */
@Composable
fun SelectionBar(
    vm: MainViewModel,
    selection: Selection,
    tracks: List<Track>,
    windowInsets: WindowInsets = TopAppBarDefaults.windowInsets,
    extra: List<Pair<String, (List<Track>) -> Unit>> = emptyList(),
) {
    val picked = tracks.filter { it.id in selection.ids }.distinctBy { it.id }
    fun on(action: (List<Track>) -> Unit): () -> Unit = {
        selection.clear()
        action(picked)
    }
    TopAppBar(
        title = { Text("${picked.size} selected", style = MaterialTheme.typography.titleMedium) },
        navigationIcon = { IconButton(onClick = selection::clear) { Icon(EarshotIcons.Close, contentDescription = "Stop selecting") } },
        actions = {
            IconButton(onClick = on { vm.addingToPlaylist = it }) {
                Icon(EarshotIcons.PlaylistAdd, contentDescription = "Add selected to playlist")
            }
            OverflowMenu(
                listOf(
                    "Select all" to { selection.pickAll(tracks) },
                    "Play next" to on { vm.enqueue(it, next = true) },
                    "Add to queue" to on { vm.enqueue(it, next = false) },
                    "Play in a new queue" to on { vm.player.playTracks(it, 0, songCount(it.size), asNew = true) },
                    if (picked.all { it.favourite }) "Remove from favourites" to on { vm.setFavourites(it, false) }
                    else "Add to favourites" to on { vm.setFavourites(it, true) },
                ) + extra.map { (label, action) -> label to on(action) } +
                    ("Remove from library" to on(vm::removeFromLibrary)),
                description = "Options for selected songs",
            )
        },
        windowInsets = windowInsets,
    )
}
