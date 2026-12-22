@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.varunvf.player.ui

import android.Manifest
import android.app.RecoverableSecurityException
import android.content.Context
import android.content.IntentSender
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.data.CannotEditException
import io.github.varunvf.player.data.SOURCE_MEDIASTORE
import io.github.varunvf.player.data.Tags
import io.github.varunvf.player.data.Track
import kotlinx.coroutines.launch

private val tagsSaver = listSaver<Tags?, String>(
    save = { t -> t?.run { listOf(title, artist, album, albumArtist, trackNumber, year, genre) }.orEmpty() },
    restore = { if (it.size < 7) null else Tags(it[0], it[1], it[2], it[3], it[4], it[5], it[6]) },
)

/** Changes what a song's file says about it. */
@Composable
fun EditTagsScreen(vm: MainViewModel, trackId: Long, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    val track = tracks.firstOrNull { it.id == trackId }
    var tags by rememberSaveable(stateSaver = tagsSaver) { mutableStateOf(null) }
    var original by rememberSaveable(stateSaver = tagsSaver) { mutableStateOf(null) }
    var problem by rememberSaveable { mutableStateOf<String?>(null) }
    var saving by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(track != null) {
        if (track == null || tags != null) return@LaunchedEffect
        vm.readTags(track)
            .onSuccess {
                original = it
                // The library's own guesses are a good start for a file with nothing in it.
                tags = it.copy(title = it.title.ifBlank { track.title })
            }
            .onFailure { problem = (it as? CannotEditException)?.message ?: "Couldn't read this song's file" }
    }

    // Tries to save again once the user has said yes, but asks only once.
    fun save(ask: ((SecurityException) -> Boolean)?) {
        val song = track ?: return
        val new = tags ?: return
        saving = true
        scope.launch {
            vm.writeTags(song, new)
                .onSuccess { onBack() }
                .onFailure {
                    val asked = it is SecurityException && ask?.invoke(it) == true
                    if (!asked) {
                        vm.message = (it as? CannotEditException)?.message
                            ?: if (it is SecurityException) "Android didn't let Earshot change this file" else "Couldn't save the tags"
                    }
                }
            saving = false
        }
    }
    fun answered(allowed: Boolean) {
        if (allowed) save(ask = null) else vm.message = "Nothing was changed"
    }
    val askForFile = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        answered(it.resultCode == android.app.Activity.RESULT_OK)
    }
    val askForStorage = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), ::answered)

    Scaffold(
        topBar = { TopAppBar(title = { Text("Edit tags") }, navigationIcon = { BackButton(onBack) }) },
        snackbarHost = { MessageHost(vm) },
    ) { pad ->
        Column(
            Modifier.padding(pad).imePadding().fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            val now = tags ?: return@Column
            TagField("Title", now.title) { tags = now.copy(title = it) }
            TagField("Artist", now.artist) { tags = now.copy(artist = it) }
            TagField("Album", now.album) { tags = now.copy(album = it) }
            TagField("Album artist", now.albumArtist) { tags = now.copy(albumArtist = it) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TagField("Track", now.trackNumber, Modifier.weight(1f), number = true) { tags = now.copy(trackNumber = it) }
                TagField("Year", now.year, Modifier.weight(1f), number = true) { tags = now.copy(year = it) }
            }
            TagField("Genre", now.genre) { tags = now.copy(genre = it) }
            Text(
                "This changes the song's file, so other apps see it too. The music itself isn't touched.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = {
                    save { error ->
                        val sender = if (track == null) null else permissionRequest(context, track, error)
                        when {
                            sender != null -> askForFile.launch(IntentSenderRequest.Builder(sender).build())
                            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q -> askForStorage.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                            else -> return@save false
                        }
                        true
                    }
                },
                enabled = !saving && now != original && now.title.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (saving) "Saving" else "Save") }
        }
    }
}

@Composable
private fun TagField(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    number: Boolean = false,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Words,
            keyboardType = if (number) KeyboardType.Number else KeyboardType.Text,
        ),
        modifier = modifier.fillMaxWidth(),
    )
}

/** Android's own question about changing this file, on versions that have one. */
private fun permissionRequest(context: Context, track: Track, error: SecurityException): IntentSender? = when {
    track.source != SOURCE_MEDIASTORE -> null
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
        MediaStore.createWriteRequest(context.contentResolver, listOf(track.uri.toUri())).intentSender
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
        (error as? RecoverableSecurityException)?.userAction?.actionIntent?.intentSender
    else -> null
}
