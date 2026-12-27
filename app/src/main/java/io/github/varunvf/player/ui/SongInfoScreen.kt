@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.varunvf.player.ui

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.data.AudioFormat
import io.github.varunvf.player.data.CoverLoader.CoverSize
import io.github.varunvf.player.data.SOURCE_PICKED
import io.github.varunvf.player.data.SongDetails
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.data.details
import io.github.varunvf.player.data.formatDuration
import java.util.Locale

/** Everything Earshot knows about a song, and the notes on it. The pencil makes the details editable in place. */
@Composable
fun SongInfoScreen(vm: MainViewModel, trackId: Long, onBack: () -> Unit, onOpenPlayer: () -> Unit, onOpenTuner: (Track) -> Unit = {}) {
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    val player by vm.player.state.collectAsStateWithLifecycle()
    val track = tracks.firstOrNull { it.id == trackId }
    val notes by remember(trackId) { vm.notesFor(trackId) }.collectAsStateWithLifecycle(emptyList())
    val changedFrom by remember(trackId) { vm.detailsInFile(trackId) }.collectAsStateWithLifecycle(null)
    val format by produceState<AudioFormat?>(null, track?.uri, track?.sizeBytes) { value = track?.let { vm.audioFormat(it) } }
    val playsClicks by produceState(false, track?.id) { value = track != null && vm.playsClicks(track) }
    // What's in the fields, or null when nothing is being edited.
    var form by rememberSaveable(stateSaver = formSaver) { mutableStateOf(null) }
    val tuning by remember(trackId) { vm.tuningFor(trackId) }.collectAsStateWithLifecycle(null)
    var settingTuning by rememberSaveable { mutableStateOf(false) }
    var discarding by rememberSaveable { mutableStateOf(false) }

    val editing = form
    val inFile = changedFrom ?: track?.details
    fun changes() = inFile?.let { form?.toDetails(it) }?.takeIf { it != track?.details }
    val stopEditing = { if (changes() != null) discarding = true else form = null }
    BackHandler(enabled = editing != null, onBack = stopEditing)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Song info") },
                navigationIcon = {
                    if (editing == null) {
                        BackButton(onBack)
                    } else {
                        IconButton(onClick = stopEditing) { Icon(EarshotIcons.Close, contentDescription = "Stop editing") }
                    }
                },
                actions = {
                    if (track != null && editing != null) {
                        TextButton(onClick = {
                            changes()?.let { vm.saveDetails(track.id, it) }
                            form = null
                        }) { Text("Save") }
                    } else if (track != null) {
                        IconButton(onClick = { form = DetailsForm(track.details) }) {
                            Icon(EarshotIcons.Edit, contentDescription = "Edit details")
                        }
                        FavouriteButton(track) { vm.toggleFavourite(track) }
                        OverflowMenu(
                            songMenu(vm, track).mapNotNull { (label, action) ->
                                when (label) {
                                    "Song info" -> null
                                    // Leaves the screen too, as there's no song to show any more.
                                    "Remove from library" -> label to { action(); onBack() }
                                    else -> label to action
                                }
                            },
                        )
                    }
                },
            )
        },
        bottomBar = { MiniPlayer(vm, onOpenPlayer) },
        snackbarHost = { MessageHost(vm) },
    ) { pad ->
        if (track == null || inFile == null) return@Scaffold
        val isCurrent = player.mediaId == track.id.toString()
        val edit = editing?.let { Editing(it, DetailsForm(inFile)) { new -> form = new } }
        LazyColumn(Modifier.padding(pad).consumeWindowInsets(pad).imePadding().fillMaxSize()) {
            item(key = "header") {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ChangeableCover(track) { vm.changingCover = track }
                    Column(Modifier.weight(1f)) {
                        val padding = PaddingValues(vertical = 2.dp)
                        val title = MaterialTheme.typography.titleLarge
                        val artist = LocalTextStyle.current.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (edit == null) {
                            Text(track.title, Modifier.padding(padding), style = title)
                            Text(track.artist ?: "Unknown artist", Modifier.padding(padding), style = artist)
                        } else {
                            Field("Title", edit.form.title, edit.file.title, title, padding) { edit.onChange(edit.form.copy(title = it)) }
                            Field("Artist", edit.form.artist, edit.file.artist.ifEmpty { "Unknown artist" }, artist, padding) {
                                edit.onChange(edit.form.copy(artist = it))
                            }
                        }
                        if (track.isMissing) Text("File not found", color = MaterialTheme.colorScheme.error)
                    }
                    if (!track.isMissing) {
                        FilledIconButton(
                            onClick = { vm.player.playTracks(listOf(track), 0, track.title) },
                            modifier = Modifier.size(52.dp),
                        ) { Icon(EarshotIcons.Play, contentDescription = "Play") }
                    }
                }
            }
            item(key = "facts") {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    if (edit != null) EditableFacts(edit)
                    SelectionContainer {
                        Column {
                            if (edit == null) Facts(detailFacts(track, format))
                            Facts(fileFacts(track, format, playsClicks))
                        }
                    }
                }
            }
            if (edit != null) {
                item(key = "about") {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text(
                            "Changes stay in Earshot. The song's file isn't touched.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (edit.form.toDetails(inFile) != inFile) {
                            OutlinedButton(onClick = { form = edit.file }, Modifier.padding(top = 8.dp)) {
                                Text("Go back to the file's details")
                            }
                        }
                    }
                }
            }
            if (edit == null) {
                item(key = "tuning") {
                    SectionLabel("Tuning and capo")
                    Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        SongTuningButton(tuning, Modifier.weight(1f)) { settingTuning = true }
                        TextButton(onClick = { onOpenTuner(track) }) { Text("Tune") }
                    }
                }
            }
            item(key = "notes") { SectionLabel("Your notes") }
            items(notes, key = { it.id }) { note ->
                NoteCard(vm, note, onSeek = { at ->
                    if (isCurrent) vm.player.seekTo(at) else vm.player.playTracks(listOf(track), 0, track.title, at)
                })
            }
            item(key = "add") { AddNote(vm, track, if (isCurrent) vm.player::position else null) }
        }
    }

    if (settingTuning && track != null) SongTuningDialog(vm, track, tuning) { settingTuning = false }
    if (discarding) {
        AlertDialog(
            onDismissRequest = { discarding = false },
            title = { Text("Discard your changes?") },
            confirmButton = {
                TextButton(onClick = {
                    discarding = false
                    form = null
                }) { Text("Discard") }
            },
            dismissButton = { TextButton(onClick = { discarding = false }) { Text("Keep editing") } },
        )
    }
}

/** The details as they're typed. An empty field means whatever the file says. */
private data class DetailsForm(
    val title: String,
    val artist: String,
    val album: String,
    val albumArtist: String,
    val trackNumber: String,
    val year: String,
    val genre: String,
) {
    constructor(d: SongDetails) : this(
        title = d.title,
        artist = d.artist.orEmpty(),
        album = d.album.orEmpty(),
        albumArtist = d.albumArtist.orEmpty(),
        trackNumber = d.trackNumber?.rem(1000)?.takeIf { it > 0 }?.toString().orEmpty(),
        year = d.year?.toString().orEmpty(),
        genre = d.genre.orEmpty(),
    )

    fun toDetails(inFile: SongDetails): SongDetails {
        fun text(typed: String) = typed.trim().ifEmpty { null }
        fun number(typed: String) = typed.toIntOrNull()?.takeIf { it > 0 }
        return SongDetails(
            title = text(title) ?: inFile.title,
            artist = text(artist) ?: inFile.artist,
            album = text(album) ?: inFile.album,
            albumArtist = text(albumArtist) ?: inFile.albumArtist,
            // The disc, in the thousands, isn't shown here, so it stays as it is.
            trackNumber = number(trackNumber)?.let { (inFile.trackNumber ?: 0) / 1000 * 1000 + it } ?: inFile.trackNumber,
            year = number(year) ?: inFile.year,
            genre = text(genre) ?: inFile.genre,
        )
    }
}

private val formSaver = listSaver<DetailsForm?, String>(
    save = { f -> f?.run { listOf(title, artist, album, albumArtist, trackNumber, year, genre) }.orEmpty() },
    restore = { if (it.size < 7) null else DetailsForm(it[0], it[1], it[2], it[3], it[4], it[5], it[6]) },
)

/** What's in the fields, next to what the song's file says. */
private class Editing(val form: DetailsForm, val file: DetailsForm, val onChange: (DetailsForm) -> Unit)

/** A new cover is kept as soon as it's picked, even while the details are still being edited. */
@Composable
private fun ChangeableCover(track: Track, onClick: () -> Unit) {
    CoverArt(
        track,
        size = 88.dp,
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "Change cover" },
        corner = 16.dp,
        resolution = CoverSize.Full,
    )
}

/**
 * Text that can be changed where it stands. It takes up the same room as [Text] with [padding]
 * would, and only a line under the words shows that it's a field. [hint] shows faintly while it's empty.
 */
@Composable
private fun Field(
    label: String,
    value: String,
    hint: String,
    style: TextStyle,
    padding: PaddingValues,
    modifier: Modifier = Modifier,
    digits: Int? = null,
    onChange: (String) -> Unit,
) {
    val colours = MaterialTheme.colorScheme
    val interactions = remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    val colour = if (style.color.isSpecified) style.color else colours.onSurface
    val line = if (focused) colours.primary else colour
    // How far the words reach. The field itself is never narrower than about ten letters.
    var reach by remember { mutableFloatStateOf(0f) }
    val measure = { layout: TextLayoutResult -> reach = (0 until layout.lineCount).maxOf(layout::getLineRight) }
    NumberSelected(
        value,
        { typed -> onChange(if (digits == null) typed.replace('\n', ' ') else typed.filter { it in '0'..'9' }.take(digits)) },
        on = digits != null,
    ) { shown, onTyped, entry ->
        BasicTextField(
            value = shown,
            onValueChange = onTyped,
            textStyle = style.copy(color = colour),
            onTextLayout = { if (value.isNotEmpty()) measure(it) },
            cursorBrush = SolidColor(colours.primary),
            interactionSource = interactions,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Words,
                keyboardType = if (digits == null) KeyboardType.Text else KeyboardType.Number,
                imeAction = ImeAction.Next,
            ),
            modifier = modifier.then(entry).fillMaxWidth().semantics { text = AnnotatedString(label) },
            decorationBox = { field ->
                // The whole width can be tapped, though the line is only as long as the words.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .drawBehind {
                            val thick = (if (focused) 2.dp else 1.dp).toPx()
                            val length = reach.coerceIn(minOf(16.dp.toPx(), size.width), size.width)
                            drawRect(line, Offset(0f, size.height - thick), Size(length, thick))
                        }
                        .padding(padding),
                ) {
                    if (value.isEmpty()) {
                        Text(
                            hint.ifEmpty { "Add" },
                            style = style,
                            color = colours.onSurfaceVariant.copy(alpha = 0.6f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            onTextLayout = measure,
                        )
                    }
                    field()
                }
            },
        )
    }
}

/** The same rows as [detailFacts], and in the same places, but with every value open for editing. */
@Composable
private fun EditableFacts(edit: Editing) {
    val form = edit.form
    val file = edit.file

    @Composable
    fun Row(label: String, value: String, hint: String, digits: Int? = null, onChange: (String) -> Unit) = FactRow(label) {
        Field(label, value, hint, MaterialTheme.typography.bodyMedium, factPadding, Modifier.weight(1f), digits, onChange)
    }
    Row("Album", form.album, file.album) { edit.onChange(form.copy(album = it)) }
    Row("Album artist", form.albumArtist, file.albumArtist) { edit.onChange(form.copy(albumArtist = it)) }
    Row("Track", form.trackNumber, file.trackNumber, digits = 3) { edit.onChange(form.copy(trackNumber = it)) }
    Row("Year", form.year, file.year, digits = 4) { edit.onChange(form.copy(year = it)) }
    Row("Genre", form.genre, file.genre) { edit.onChange(form.copy(genre = it)) }
}

/** The facts that can be edited, besides the title and artist at the top. */
private fun detailFacts(track: Track, format: AudioFormat?): List<Pair<String, String>> = listOfNotNull(
    track.album?.let { "Album" to it },
    track.albumArtist?.takeIf { it != track.artist }?.let { "Album artist" to it },
    track.trackNumber?.let { "Track" to trackLabel(it) },
    track.year?.let { "Year" to it.toString() },
    (track.genre ?: format?.genre)?.let { "Genre" to it },
)

/** The facts that can't be edited. */
@Composable
private fun fileFacts(track: Track, format: AudioFormat?, playsClicks: Boolean): List<Pair<String, String>> {
    val context = LocalContext.current
    val now = System.currentTimeMillis()
    fun day(ms: Long) = DateUtils.formatDateTime(context, ms, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR)
    return listOfNotNull(
        format?.composer?.let { "Composer" to it },
        "Length" to formatDuration(track.durationMs),
        "Played" to listOfNotNull(
            when (track.playCount) {
                0 -> "Never"
                1 -> "Once"
                else -> "${track.playCount} times"
            },
            track.lastPlayedAt?.let { "last " + DateUtils.getRelativeTimeSpanString(it, now, DateUtils.MINUTE_IN_MILLIS) },
        ).joinToString(" · "),
        "Added" to day(track.dateAddedSec * 1000),
        if (track.isScoreOnly) null else "Format" to listOfNotNull(
            formatName(track),
            format?.bitrate?.let { "${it / 1000} kbps" },
            format?.sampleRate?.let { "${trimZero(it / 1000.0)} kHz" },
            format?.channels?.let { if (it == 1) "mono" else if (it == 2) "stereo" else "$it channels" },
        ).joinToString(" · ").ifEmpty { "Unknown" },
        "Size" to Formatter.formatShortFileSize(context, track.sizeBytes),
        if (track.isScoreOnly) "Recording" to "None. Earshot plays ${if (playsClicks) "a metronome" else "the score"}" else (if (track.source == SOURCE_PICKED) "File" else "Location") to (track.path ?: track.folder),
    )
}

@Composable
private fun Facts(facts: List<Pair<String, String>>) {
    for ((label, value) in facts) {
        FactRow(label) { Text(value, Modifier.weight(1f).padding(factPadding), style = MaterialTheme.typography.bodyMedium) }
    }
}

private val factPadding = PaddingValues(vertical = 5.dp)

@Composable
private fun FactRow(label: String, value: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth()) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(96.dp).padding(factPadding),
        )
        value()
    }
}

/** Android's index gives disc 2, track 7 as 2007. */
private fun trackLabel(number: Int): String =
    if (number >= 1000) "${number % 1000} on disc ${number / 1000}" else number.toString()

private fun trimZero(value: Double) = String.format(Locale.ROOT, "%.1f", value).removeSuffix(".0")

private fun formatName(track: Track): String? = when (track.mimeType) {
    "audio/mpeg" -> "MP3"
    "audio/mp4", "audio/x-m4a", "audio/m4a" -> "M4A"
    "audio/flac", "audio/x-flac" -> "FLAC"
    "audio/ogg", "application/ogg" -> "Ogg"
    "audio/opus" -> "Opus"
    "audio/x-wav", "audio/wav" -> "WAV"
    else -> track.mimeType?.substringAfter('/')
}
