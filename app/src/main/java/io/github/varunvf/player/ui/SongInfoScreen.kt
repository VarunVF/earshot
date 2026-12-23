@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.varunvf.player.ui

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
fun SongInfoScreen(vm: MainViewModel, trackId: Long, onBack: () -> Unit, onOpenPlayer: () -> Unit) {
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    val player by vm.player.state.collectAsStateWithLifecycle()
    val track = tracks.firstOrNull { it.id == trackId }
    val notes by remember(trackId) { vm.notesFor(trackId) }.collectAsStateWithLifecycle(emptyList())
    val changedFrom by remember(trackId) { vm.detailsInFile(trackId) }.collectAsStateWithLifecycle(null)
    val format by produceState<AudioFormat?>(null, track?.uri, track?.sizeBytes) { value = track?.let { vm.audioFormat(it) } }
    // What's in the fields, or null when nothing is being edited.
    var form by rememberSaveable(stateSaver = formSaver) { mutableStateOf(null) }
    var discarding by rememberSaveable { mutableStateOf(false) }

    val editing = form
    if (track != null && editing != null) {
        val inFile = changedFrom ?: track.details
        fun changes() = form?.toDetails(inFile)?.takeIf { it != track.details }
        val close = { if (changes() != null) discarding = true else form = null }
        BackHandler(onBack = close)
        EditDetails(
            track,
            format,
            inFile,
            editing,
            onChange = { form = it },
            onChangeCover = { vm.changingCover = track },
            onClose = close,
            onSave = {
                changes()?.let { vm.saveDetails(track.id, it) }
                form = null
            },
            messages = { MessageHost(vm) },
        )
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
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Song info") },
                navigationIcon = { BackButton(onBack) },
                actions = {
                    if (track != null) {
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
        if (track == null) return@Scaffold
        val isCurrent = player.mediaId == track.id.toString()
        LazyColumn(Modifier.padding(pad).fillMaxSize()) {
            item(key = "header") {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ChangeableCover(track) { vm.changingCover = track }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(track.title, style = MaterialTheme.typography.titleLarge)
                        Text(track.artist ?: "Unknown artist", color = MaterialTheme.colorScheme.onSurfaceVariant)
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
            item(key = "facts") { Facts(track, format) }
            item(key = "notes") { SectionLabel("Your notes") }
            items(notes, key = { it.id }) { note ->
                NoteCard(vm, note, onSeek = { at ->
                    if (isCurrent) vm.player.seekTo(at) else vm.player.playTracks(listOf(track), 0, track.title, at)
                })
            }
            item(key = "add") { AddNote(vm, track, if (isCurrent) vm.player::position else null) }
        }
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

/** Song info with its fields open for editing. */
@Composable
private fun EditDetails(
    track: Track,
    format: AudioFormat?,
    inFile: SongDetails,
    form: DetailsForm,
    onChange: (DetailsForm) -> Unit,
    onChangeCover: () -> Unit,
    onClose: () -> Unit,
    onSave: () -> Unit,
    messages: @Composable () -> Unit,
) {
    val file = DetailsForm(inFile)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Edit song") },
                navigationIcon = {
                    IconButton(onClick = onClose) { Icon(EarshotIcons.Close, contentDescription = "Stop editing") }
                },
                actions = { TextButton(onClick = onSave) { Text("Save") } },
            )
        },
        snackbarHost = messages,
    ) { pad ->
        Column(
            Modifier.padding(pad).consumeWindowInsets(pad).imePadding().fillMaxSize()
                .verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    ChangeableCover(track, onChangeCover)
                    Field("Title", form.title, file.title, Modifier.weight(1f), lines = 3) { onChange(form.copy(title = it)) }
                }
                Field("Artist", form.artist, file.artist) { onChange(form.copy(artist = it)) }
                Field("Album", form.album, file.album) { onChange(form.copy(album = it)) }
                Field("Album artist", form.albumArtist, file.albumArtist) { onChange(form.copy(albumArtist = it)) }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Field("Track", form.trackNumber, file.trackNumber, Modifier.weight(1f), digits = 3) {
                        onChange(form.copy(trackNumber = it))
                    }
                    Field("Year", form.year, file.year, Modifier.weight(1f), digits = 4) { onChange(form.copy(year = it)) }
                }
                Field("Genre", form.genre, file.genre) { onChange(form.copy(genre = it)) }
                Text(
                    "Changes stay in Earshot. The song's file isn't touched.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (form.toDetails(inFile) != inFile) {
                    OutlinedButton(onClick = { onChange(file) }) { Text("Go back to the file's details") }
                }
            }
            FactList(fileFacts(track, format))
        }
    }
}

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

/** Shows [inFile] underneath when it's empty, since that's what an empty field goes back to. */
@Composable
private fun Field(
    label: String,
    value: String,
    inFile: String,
    modifier: Modifier = Modifier,
    lines: Int = 1,
    digits: Int? = null,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { typed ->
            onChange(if (digits == null) typed.replace('\n', ' ') else typed.filter { it in '0'..'9' }.take(digits))
        },
        label = { Text(label) },
        supportingText = if (value.isNotBlank() || inFile.isEmpty()) {
            null
        } else {
            ({ Text("From the file: $inFile", maxLines = 1, overflow = TextOverflow.Ellipsis) })
        },
        singleLine = lines == 1,
        maxLines = lines,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Words,
            keyboardType = if (digits == null) KeyboardType.Text else KeyboardType.Number,
            imeAction = ImeAction.Next,
        ),
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
private fun Facts(track: Track, format: AudioFormat?) {
    FactList(
        listOfNotNull(
            track.album?.let { "Album" to (if (track.year == null) it else "$it (${track.year})") },
            track.albumArtist?.takeIf { it != track.artist }?.let { "Album artist" to it },
            track.trackNumber?.let { "Track" to trackLabel(it) },
            track.year?.takeIf { track.album == null }?.let { "Year" to it.toString() },
            (track.genre ?: format?.genre)?.let { "Genre" to it },
        ) + fileFacts(track, format),
    )
}

/** The facts that can't be edited. */
@Composable
private fun fileFacts(track: Track, format: AudioFormat?): List<Pair<String, String>> {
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
        "Format" to listOfNotNull(
            formatName(track),
            format?.bitrate?.let { "${it / 1000} kbps" },
            format?.sampleRate?.let { "${trimZero(it / 1000.0)} kHz" },
            format?.channels?.let { if (it == 1) "mono" else if (it == 2) "stereo" else "$it channels" },
        ).joinToString(" · ").ifEmpty { "Unknown" },
        "Size" to Formatter.formatShortFileSize(context, track.sizeBytes),
        (if (track.source == SOURCE_PICKED) "File" else "Location") to (track.path ?: track.folder),
    )
}

@Composable
private fun FactList(facts: List<Pair<String, String>>) {
    SelectionContainer {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((label, value) in facts) {
                Row(Modifier.fillMaxWidth()) {
                    Text(
                        label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(96.dp),
                    )
                    Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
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
