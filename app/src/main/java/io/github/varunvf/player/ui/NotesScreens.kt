package io.github.varunvf.player.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.data.Lyrics
import io.github.varunvf.player.data.Note
import io.github.varunvf.player.data.Track

/** A song's notes, with ways to add and change them. Tapping one with a time goes there. */
@Composable
fun NotesList(
    vm: MainViewModel,
    track: Track,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    /** Where the song is now, or null if it isn't playing. */
    position: (() -> Long)? = null,
) {
    val notes by remember(track.id) { vm.notesFor(track.id) }.collectAsStateWithLifecycle(null)
    val all = notes ?: return
    LazyColumn(modifier.fillMaxSize()) {
        item(key = "add") { AddNoteButtons(vm, track, position) }
        if (all.isEmpty()) {
            item(key = "empty") {
                Text(
                    "Notes with a time show up on the seek bar, and appear as the song reaches them.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
        items(all, key = { it.id }) { NoteRow(vm, it, onSeek) }
    }
}

@Composable
fun AddNoteButtons(vm: MainViewModel, track: Track, position: (() -> Long)?) {
    var adding by remember(track.id) { mutableStateOf<Note?>(null) }
    FlowRow(
        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        fun note(at: Long?) = Note(trackId = track.id, positionMs = at, text = "", createdAt = System.currentTimeMillis())
        if (position != null) Button(onClick = { adding = note(position()) }) { Text("Note at this moment") }
        OutlinedButton(onClick = { adding = note(null) }) { Text("Note about the song") }
    }
    adding?.let { NoteDialog(it, onSave = vm::saveNote, onDismiss = { adding = null }) }
}

@Composable
fun NoteRow(vm: MainViewModel, note: Note, onSeek: (Long) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    ListItem(
        onClick = { note.positionMs?.let(onSeek) ?: run { editing = true } },
        overlineContent = { Text(note.positionMs?.let(::formatPosition) ?: "Whole song") },
        trailingContent = {
            OverflowMenu(
                listOf("Edit" to { editing = true }, "Delete" to { vm.deleteNote(note) }),
                description = "Options for this note",
            )
        },
    ) { Text(note.text) }
    if (editing) NoteDialog(note, onSave = vm::saveNote, onDismiss = { editing = false })
}

@Composable
private fun NoteDialog(note: Note, onSave: (Note) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(note.text) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(note.positionMs?.let { "Note at ${formatPosition(it)}" } ?: "Note about the song") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("Note") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    onSave(note.copy(text = text.trim()))
                },
                enabled = text.isNotBlank(),
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Lyrics that follow the song if they have times. Tapping a line goes there. */
@Composable
fun LyricsPane(vm: MainViewModel, track: Track, position: () -> Long) {
    val found by remember(track.id) { vm.lyricsFor(track) }.collectAsStateWithLifecycle(null)
    // File managers disagree on the type of an .lrc file, so allow any and check the contents.
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.addLyrics(track, uri)
    }
    val result = found ?: return // Still reading the file.
    val lyrics = result.lyrics
    if (lyrics == null) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("No lyrics in this song's file", color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onClick = { pick.launch(arrayOf("*/*")) }) { Text("Add an .lrc or text file") }
        }
        return
    }
    LyricLines(lyrics, position, onSeek = vm.player::seekTo) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { pick.launch(arrayOf("*/*")) }) { Text("Use another file") }
            if (result.addedByUser) {
                TextButton(onClick = { vm.removeLyrics(track) }) { Text("Remove these lyrics") }
            }
        }
    }
}

@Composable
private fun LyricLines(lyrics: Lyrics, position: () -> Long, onSeek: (Long) -> Unit, footer: @Composable () -> Unit) {
    val current by remember(lyrics) { derivedStateOf { if (lyrics.synced) lyrics.lineAt(position()) else -1 } }
    val list = rememberLazyListState()
    LaunchedEffect(lyrics, current) {
        // Leaves the list alone while the user is scrolling through it.
        if (current >= 0 && !list.isScrollInProgress) {
            list.animateScrollToItem(current, scrollOffset = -list.layoutInfo.viewportSize.height / 3)
        }
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        state = list,
        contentPadding = PaddingValues(horizontal = 28.dp, vertical = 16.dp),
    ) {
        itemsIndexed(lyrics.lines) { index, line ->
            val time = line.timeMs
            Text(
                line.text.ifEmpty { " " },
                style = if (lyrics.synced) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyLarge,
                color = when {
                    !lyrics.synced -> MaterialTheme.colorScheme.onSurface
                    index == current -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (time != null) Modifier.clickable { onSeek(time) } else Modifier)
                    .padding(vertical = if (lyrics.synced) 8.dp else 2.dp),
            )
        }
        item(key = "footer") { footer() }
    }
}
