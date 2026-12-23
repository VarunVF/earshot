package io.github.varunvf.player.ui

import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.data.Lyrics
import io.github.varunvf.player.data.Note
import io.github.varunvf.player.data.Track
import kotlinx.coroutines.delay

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
        items(all, key = { it.id }) { NoteCard(vm, it, onSeek) }
        item(key = "add") { AddNote(vm, track, position) }
        if (all.isEmpty()) {
            item(key = "empty") {
                Text(
                    "Notes with a time show up on the seek bar, and appear as the song reaches them.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
    }
}

/** Adds a note about this moment in the song if it's playing, or about the whole song. The editor can switch between them. */
@Composable
fun AddNote(vm: MainViewModel, track: Track, position: (() -> Long)?) {
    var adding by remember(track.id) { mutableStateOf<Note?>(null) }
    fun note(at: Long?) = Note(trackId = track.id, positionMs = at, text = "", createdAt = System.currentTimeMillis())
    val now by produceState(position?.invoke(), track.id, position) {
        while (position != null) {
            value = position()
            delay(500)
        }
    }
    Row(
        Modifier
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .fillMaxWidth()
            .clip(NoteShape)
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), NoteShape)
            .clickable(role = Role.Button) { adding = note(now) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            EarshotIcons.Plus,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 14.dp).size(20.dp),
        )
        Text(
            now?.let { "Add a note at ${formatPosition(it)}" } ?: "Add a note",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 14.dp),
        )
    }
    adding?.let { NoteDialog(it, isNew = true, onSave = vm::saveNote, onDismiss = { adding = null }) }
}

@Composable
fun NoteCard(vm: MainViewModel, note: Note, onSeek: (Long) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    val context = LocalContext.current
    Row(
        Modifier
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .fillMaxWidth()
            .clip(NoteShape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable { note.positionMs?.let(onSeek) ?: run { editing = true } }
            .padding(start = 14.dp),
    ) {
        Column(Modifier.weight(1f).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                buildAnnotatedString {
                    note.positionMs?.let {
                        withStyle(SpanStyle(color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.SemiBold)) {
                            append(formatPosition(it))
                        }
                        append("  ")
                    }
                    append(note.text)
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            val day = DateUtils.formatDateTime(context, note.createdAt, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH)
            Text(
                if (note.positionMs == null) "Whole song · $day" else "Added $day",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        OverflowMenu(
            listOf("Edit" to { editing = true }, "Delete" to { vm.deleteNote(note) }),
            description = "Options for this note",
        )
    }
    if (editing) NoteDialog(note, onSave = vm::saveNote, onDismiss = { editing = false })
}

private val NoteShape = RoundedCornerShape(16.dp)

@Composable
private fun NoteDialog(note: Note, onSave: (Note) -> Unit, onDismiss: () -> Unit, isNew: Boolean = false) {
    var text by rememberSaveable { mutableStateOf(note.text) }
    var at by rememberSaveable { mutableStateOf(note.positionMs) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(at?.let { "Note at ${formatPosition(it)}" } ?: "Note about the song") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val time = note.positionMs
                if (isNew && time != null) {
                    val colors = SegmentedButtonDefaults.colors(
                        activeContainerColor = MaterialTheme.colorScheme.secondary,
                        activeContentColor = MaterialTheme.colorScheme.onSecondary,
                        activeBorderColor = MaterialTheme.colorScheme.outline,
                        inactiveContainerColor = Color.Transparent,
                        inactiveContentColor = MaterialTheme.colorScheme.onSurface,
                        inactiveBorderColor = MaterialTheme.colorScheme.outline,
                    )
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        listOf(time, null).forEachIndexed { index, choice ->
                            SegmentedButton(
                                selected = at == choice,
                                onClick = { at = choice },
                                shape = SegmentedButtonDefaults.itemShape(index, count = 2),
                                colors = colors,
                            ) { Text(choice?.let { "At ${formatPosition(it)}" } ?: "Whole song", maxLines = 1) }
                        }
                    }
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Note") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    onSave(note.copy(positionMs = at, text = text.trim()))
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
