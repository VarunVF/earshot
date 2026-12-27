@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.varunvf.player.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** Songs the user took out of the library, to bring back. */
@Composable
fun RemovedSongsScreen(vm: MainViewModel, onBack: () -> Unit) {
    val removed by vm.removedTracks.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Removed songs") },
                navigationIcon = { BackButton(onBack) },
                actions = {
                    if (removed.size > 1) TextButton(onClick = { vm.bringBack(removed) }) { Text("Bring back all") }
                },
            )
        },
        snackbarHost = { MessageHost(vm) },
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize()) {
            item(key = "about") {
                Text(
                    if (removed.isEmpty()) "No removed songs."
                    else "Earshot hides these everywhere, but doesn't delete their files. A song you bring back has its notes, " +
                        "favourite and places in playlists as before." +
                        // The song has its places now, but it can still be had by itself, such as if that was the wrong song.
                        if (removed.any { it.isScoreOnly }) " A score that has gone to its recording comes back without those places." else "",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            items(removed, key = { it.id }) { track ->
                ListItem(
                    headlineContent = { Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = {
                        Text(
                            listOfNotNull(track.artist, track.folder).joinToString(" · "),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingContent = { CoverArt(track, size = 52.dp) },
                    trailingContent = {
                        TextButton(
                            onClick = { vm.bringBack(listOf(track)) },
                            modifier = Modifier.semantics { contentDescription = "Bring back ${track.title}" },
                        ) { Text("Bring back") }
                    },
                    modifier = Modifier.animateItem(),
                )
            }
        }
    }
}
