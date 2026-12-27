@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.varunvf.player.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.varunvf.player.data.FolderClassifier
import io.github.varunvf.player.data.FoundAudio
import io.github.varunvf.player.data.ScanReview
import io.github.varunvf.player.data.formatDuration

/** After the first import: offers only files that are new, and points out songs whose file is gone. */
@Composable
fun ReviewScreen(vm: MainViewModel, onBack: () -> Unit, onDone: () -> Unit, onChooseFolders: () -> Unit) {
    val permission = rememberAudioPermission(onGranted = vm::checkForNewMusic)
    val review = vm.review
    ForgetTicksFromLastTime(vm.fileTicks)
    val suggested = remember(review) { review?.suggested().orEmpty() }
    val ticked = remember(review, vm.fileTicks.changes) {
        val offered = (review?.newFiles.orEmpty() + review?.leftOut.orEmpty()).mapTo(HashSet()) { it.uri }
        ticks(suggested, vm.fileTicks.changes, offered)
    }
    val tick = { now: Set<String> -> vm.fileTicks.change(ticked, now) }
    var showLeftOut by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("New music", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { BackButton(onBack) },
                actions = { TextButton(onClick = onChooseFolders) { Text("Music folders") } },
            )
        },
        bottomBar = {
            if (!permission.denied && !vm.checking && review != null && (review.newFiles.isNotEmpty() || ticked.isNotEmpty())) {
                Surface(tonalElevation = 3.dp) {
                    Button(
                        onClick = { vm.applyReview(ticked, onDone) },
                        enabled = !vm.importing,
                        modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
                    ) {
                        Text(if (ticked.isEmpty()) "Leave all of these out" else "Add ${songCount(ticked.size)}")
                    }
                }
            }
        },
        snackbarHost = { MessageHost(vm) },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when {
                permission.denied -> PermissionDenied(permission)
                vm.checking -> Column(
                    Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator()
                    Text("Looking for new music…")
                }
                review != null -> LazyColumn(Modifier.fillMaxSize()) {
                    item(key = "intro") {
                        Text(
                            if (review.newFiles.isEmpty()) {
                                "No new music on this phone since you last looked."
                            } else {
                                "Untick anything you don't want. Earshot won't offer it again."
                            },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                    fileGroups("new", review.newFiles, ticked, tick)

                    if (review.leftOut.isNotEmpty()) {
                        item(key = "left-out") {
                            HorizontalDivider()
                            ListItem(
                                onClick = { showLeftOut = !showLeftOut },
                                supportingContent = { Text("Tick one to add it after all") },
                                trailingContent = { Text(if (showLeftOut) "Hide" else "Show") },
                            ) { Text("${files(review.leftOut.size)} you left out before") }
                        }
                        if (showLeftOut) fileGroups("left-out", review.leftOut, ticked, tick)
                    }

                    if (review.missing.isNotEmpty()) {
                        item(key = "missing") {
                            HorizontalDivider()
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    "${songCount(review.missing.size)} can't be found",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    "They may have been deleted, or be on a memory card that isn't inserted. " +
                                        "If they come back, they'll play again.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                OutlinedButton(onClick = { removing = true }) { Text("Remove from library") }
                            }
                        }
                        items(review.missing, key = { "missing-${it.id}" }) { track ->
                            ListItem(
                                supportingContent = {
                                    Text(
                                        listOfNotNull(track.artist, track.folder).joinToString(" · "),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                            ) { Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                }
            }
        }
    }

    if (removing && review != null) {
        ConfirmDialog(
            title = "Remove ${songCount(review.missing.size)}?",
            text = "They'll also leave your playlists. If their files turn up again, add them and they'll be back in place, " +
                "with their notes, lyrics and everything else.",
            confirm = "Remove",
            onConfirm = vm::removeMissing,
            onDismiss = { removing = false },
        )
    }
}

/** Files under a heading for each folder, which ticks or unticks the whole folder. */
private fun LazyListScope.fileGroups(
    id: String,
    files: List<FoundAudio>,
    ticked: Set<String>,
    onTick: (Set<String>) -> Unit,
) {
    for ((folder, inFolder) in files.groupBy { it.folder }.toList().sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.first })) {
        val uris = inFolder.map { it.uri }
        val on = uris.count { it in ticked }
        item(key = "$id-folder-$folder") {
            ListItem(
                onClick = { onTick(if (on == uris.size) ticked - uris.toSet() else ticked + uris) },
                supportingContent = { Text(files(inFolder.size)) },
                trailingContent = {
                    TriStateCheckbox(
                        state = when (on) {
                            0 -> ToggleableState.Off
                            uris.size -> ToggleableState.On
                            else -> ToggleableState.Indeterminate
                        },
                        onClick = null,
                    )
                },
            ) { Text(folder, color = MaterialTheme.colorScheme.primary) }
        }
        items(inFolder, key = { "$id-${it.uri}" }) { file ->
            ListItem(
                checked = file.uri in ticked,
                onCheckedChange = { onTick(if (it) ticked + file.uri else ticked - file.uri) },
                supportingContent = {
                    Text(
                        listOfNotNull(file.artist, formatDuration(file.durationMs)).joinToString(" · "),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                trailingContent = { Checkbox(checked = file.uri in ticked, onCheckedChange = null) },
            ) { Text(file.title, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/** Everything new starts ticked, except in folders that look like recordings or sounds. */
private fun ScanReview.suggested(): Set<String> =
    newFiles.groupBy { it.root }
        .filterNot { (root, files) -> FolderClassifier.looksLikeNotMusic(root, files.size, files.count { it.isShort }) }
        .values.flatten().mapTo(HashSet()) { it.uri }

private fun files(n: Int) = if (n == 1) "1 file" else "$n files"
