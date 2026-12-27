package io.github.varunvf.player.ui

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
        PaneButton("Add note at ${formatPosition(now ?: 0)}", EarshotIcons.Plus, onClick = add)
    }
}

/**
 * Beside the song's title in the player. A song with no notes offers to add one at this moment, and after that it's
 * how many there are, and opens them. [count] is null until they're read.
 */
@Composable
fun NotesButton(vm: MainViewModel, track: Track, count: Int?, position: () -> Long, onOpen: () -> Unit) {
    NoteAdder(vm, track, position) { _, add ->
        FilledTonalButton(
            onClick = if (count == 0) add else onOpen,
            modifier = Modifier.height(36.dp),
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.secondary,
            ),
            contentPadding = PaddingValues(horizontal = 12.dp),
        ) {
            Icon(
                if (count == 0) EarshotIcons.NoteAdd else EarshotIcons.Note,
                contentDescription = if (count == null) "Notes" else null,
                modifier = Modifier.size(20.dp),
            )
            if (count != null) {
                Text(
                    if (count == 0) "Add note" else "$count",
                    maxLines = 1,
                    modifier = Modifier
                        .padding(start = 6.dp)
                        .semantics { if (count > 0) contentDescription = if (count == 1) "1 note" else "$count notes" },
                )
            }
        }
    }
}

/** The one thing to do at the top of a pane in the player. */
@Composable
fun PaneButton(text: String, icon: ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = modifier,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.secondary,
            contentColor = MaterialTheme.colorScheme.onSecondary,
        ),
        contentPadding = PaddingValues(start = 12.dp, end = 16.dp),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
        Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 6.dp))
    }
}

/** Opens the editor for a new note when [button] calls add. The note is for the time the button was given. */
@Composable
private fun NoteAdder(
    vm: MainViewModel,
    track: Track,
    position: (() -> Long)?,
    lifecycle: androidx.lifecycle.Lifecycle = shownLifecycle(),
    button: @Composable (now: Long?, add: () -> Unit) -> Unit,
) {
    val now by produceState(position?.invoke(), track.id, position) {
        if (position == null) value = null // Its song isn't the one playing any more.
        while (position != null) {
            lifecycle.awaitShown()
            value = position()
            delay(500)
        }
    }
    button(now) { vm.openingNote = Note(trackId = track.id, positionMs = now, text = "", createdAt = System.currentTimeMillis()) }
}

private val noteSaver = listSaver<Note?, Any?>(
    save = { note -> note?.run { listOf(id, trackId, positionMs, text, createdAt) }.orEmpty() },
    restore = { (id, trackId, at, text, createdAt) -> Note(id as Long, trackId as Long, at as Long?, text as String, createdAt as Long) },
)

/**
 * Where notes are written. It sits above the screens, so that what's being written stays when the next song
 * starts or the phone is turned.
 */
@Composable
fun NoteEditor(vm: MainViewModel) {
    var note by rememberSaveable(stateSaver = noteSaver) { mutableStateOf<Note?>(null) }
    LaunchedEffect(vm.openingNote) {
        // One that's already being written stays. Two quick taps can ask for two notes.
        if (note == null) note = vm.openingNote
        vm.openingNote = null
    }
    note?.let { NoteDialog(it, onSave = vm::saveNote, onDismiss = { note = null }, isNew = it.id == 0L) }
}

private const val SHORT_NOTE_LINES = 4

@Composable
fun NoteCard(vm: MainViewModel, note: Note, onSeek: (Long) -> Unit, isReached: Boolean = false) {
    val edit = { vm.openingNote = note }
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
                if (time == null) edit() else onSeek(time)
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
            listOf("Edit" to edit, "Delete" to { vm.deleteNote(note) }),
            description = "Options for this note",
        )
    }
}

private val NoteShape = RoundedCornerShape(16.dp)

@Composable
private fun NoteDialog(note: Note, onSave: (Note) -> Unit, onDismiss: () -> Unit, isNew: Boolean) {
    var text by rememberSaveable { mutableStateOf(note.text) }
    var at by rememberSaveable { mutableStateOf(note.positionMs) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        // A tap beside the keyboard shouldn't throw away what was written or picked.
        properties = DialogProperties(dismissOnClickOutside = text == note.text && at == note.positionMs),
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
