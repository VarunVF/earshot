@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.varunvf.player.ui

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.data.AudioFormat
import io.github.varunvf.player.data.CoverLoader.CoverSize
import io.github.varunvf.player.data.SOURCE_PICKED
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.data.formatDuration
import java.util.Locale

/** Everything Earshot knows about a song, and the notes on it. */
@Composable
fun SongInfoScreen(vm: MainViewModel, trackId: Long, onBack: () -> Unit, onOpenPlayer: () -> Unit, onEditTags: () -> Unit) {
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    val player by vm.player.state.collectAsStateWithLifecycle()
    val track = tracks.firstOrNull { it.id == trackId }
    val notes by remember(trackId) { vm.notesFor(trackId) }.collectAsStateWithLifecycle(emptyList())
    val format by produceState<AudioFormat?>(null, track?.uri, track?.sizeBytes) { value = track?.let { vm.audioFormat(it) } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Song info") },
                navigationIcon = { BackButton(onBack) },
                actions = {
                    if (track != null) {
                        FavouriteButton(track) { vm.toggleFavourite(track) }
                        OverflowMenu(
                            songMenu(vm, track, *listOfNotNull(("Edit tags" to onEditTags).takeIf { !track.isMissing }).toTypedArray())
                                .mapNotNull { (label, action) ->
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
                    CoverArt(
                        track,
                        size = 88.dp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .clickable(role = Role.Button) { vm.changingCover = track }
                            .semantics { contentDescription = "Change cover" },
                        corner = 16.dp,
                        resolution = CoverSize.Full,
                    )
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

@Composable
private fun Facts(track: Track, format: AudioFormat?) {
    val context = LocalContext.current
    val now = System.currentTimeMillis()
    fun day(ms: Long) = DateUtils.formatDateTime(context, ms, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR)
    val facts = listOfNotNull(
        track.album?.let { "Album" to (if (track.year == null) it else "$it (${track.year})") },
        track.albumArtist?.takeIf { it != track.artist }?.let { "Album artist" to it },
        track.trackNumber?.let { "Track" to trackLabel(it) },
        track.year?.takeIf { track.album == null }?.let { "Year" to it.toString() },
        format?.genre?.let { "Genre" to it },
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
