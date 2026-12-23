package io.github.varunvf.player.ui

import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.data.Lyrics
import io.github.varunvf.player.data.Note
import io.github.varunvf.player.data.Track
import kotlinx.coroutines.delay

/** The notes of the song that's playing. Tapping one with a time goes there, and the one the song has reached stands out. */
@Composable
fun NotesList(vm: MainViewModel, track: Track, position: () -> Long, onSeek: (Long) -> Unit, modifier: Modifier = Modifier) {
    val notes by remember(track.id) { vm.notesFor(track.id) }.collectAsStateWithLifecycle(null)
    val all = notes ?: return
    if (all.isEmpty()) {
        Text(
            "No notes yet. Notes with a time show up on the seek bar, and appear as the song reaches them.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier.padding(16.dp),
        )
        return
    }
    val reached by remember(all, position) {
        derivedStateOf {
            val now = position()
            all.mapNotNull { it.positionMs }.filter { it <= now }.maxOrNull()
        }
    }
    Box(modifier.fillMaxSize().padding(bottom = 8.dp)) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = FadeHeight)) {
            items(all, key = { it.id }) { NoteCard(vm, it, onSeek, isReached = it.positionMs != null && it.positionMs == reached) }
        }
        // Lets the notes fade out above the song's title instead of being cut off against it.
        val background = MaterialTheme.colorScheme.background
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(FadeHeight)
                .background(Brush.verticalGradient(listOf(background.copy(alpha = 0f), background))),
        )
    }
}

private val FadeHeight = 28.dp

/** Adds a note about this moment in the song if it's playing, or about the whole song. The editor can switch between them. */
@Composable
fun AddNote(vm: MainViewModel, track: Track, position: (() -> Long)?) {
    NoteAdder(vm, track, position) { now, add ->
        Row(
            Modifier
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .fillMaxWidth()
                .clip(NoteShape)
                .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), NoteShape)
                .clickable(role = Role.Button, onClick = add),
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
    }
}

/** [AddNote] as a button for the top of the notes, where it stays in reach however far they scroll. */
@Composable
fun AddNoteButton(vm: MainViewModel, track: Track, position: () -> Long) {
    NoteAdder(vm, track, position) { now, add ->
        Button(
            onClick = add,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.secondary,
                contentColor = MaterialTheme.colorScheme.onSecondary,
            ),
            contentPadding = PaddingValues(start = 12.dp, end = 16.dp),
        ) {
            Icon(EarshotIcons.Plus, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(
                "Add note at ${formatPosition(now ?: 0)}",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 6.dp),
            )
        }
    }
}

/** Opens the editor for a new note when [button] calls add. The note is for the time the button was given. */
@Composable
private fun NoteAdder(
    vm: MainViewModel,
    track: Track,
    position: (() -> Long)?,
    button: @Composable (now: Long?, add: () -> Unit) -> Unit,
) {
    var adding by remember(track.id) { mutableStateOf<Note?>(null) }
    val now by produceState(position?.invoke(), track.id, position) {
        while (position != null) {
            value = position()
            delay(500)
        }
    }
    button(now) { adding = Note(trackId = track.id, positionMs = now, text = "", createdAt = System.currentTimeMillis()) }
    adding?.let { NoteDialog(it, isNew = true, onSave = vm::saveNote, onDismiss = { adding = null }) }
}

private const val SHORT_NOTE_LINES = 4

@Composable
fun NoteCard(vm: MainViewModel, note: Note, onSeek: (Long) -> Unit, isReached: Boolean = false) {
    var editing by remember { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var isLong by remember(note.text) { mutableStateOf(false) }
    val context = LocalContext.current
    val colours = MaterialTheme.colorScheme
    val time = note.positionMs
    Row(
        Modifier
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .fillMaxWidth()
            .clip(NoteShape)
            .background(if (isReached) colours.secondaryContainer else colours.surfaceContainer)
            .clickable(onClickLabel = if (time == null) "Edit" else "Go to ${formatPosition(time)}") {
                if (time == null) editing = true else onSeek(time)
            }
            .semantics { if (isReached) stateDescription = "Playing now" }
            .padding(start = 14.dp),
    ) {
        Column(Modifier.weight(1f).padding(vertical = 12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    time?.let(::formatPosition) ?: "Whole song",
                    style = MaterialTheme.typography.labelMedium,
                    color = when {
                        isReached -> colours.onSecondary
                        time != null -> colours.secondary
                        else -> colours.onSurfaceVariant
                    },
                    modifier = Modifier
                        .background(
                            when {
                                isReached -> colours.secondary
                                time != null -> colours.secondary.copy(alpha = 0.16f)
                                else -> colours.surfaceContainerHighest
                            },
                            CircleShape,
                        )
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                )
                Text(
                    DateUtils.formatDateTime(context, note.createdAt, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH),
                    style = MaterialTheme.typography.bodySmall,
                    color = colours.onSurfaceVariant,
                )
            }
            Text(
                note.text,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = if (expanded) Int.MAX_VALUE else SHORT_NOTE_LINES,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { if (!expanded) isLong = it.hasVisualOverflow },
                modifier = Modifier.padding(top = 8.dp),
            )
            if (isLong || expanded) {
                Text(
                    if (expanded) "Show less" else "Read more",
                    style = MaterialTheme.typography.labelLarge,
                    color = colours.secondary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button) { expanded = !expanded }
                        .padding(top = 8.dp, bottom = 8.dp, end = 16.dp),
                )
            }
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
                // Not in the lettering of headings, which the song's title just below has.
                style = MaterialTheme.typography.run { if (lyrics.synced) titleMedium.copy(fontSize = 19.sp, lineHeight = 27.sp) else bodyLarge },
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
