@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.varunvf.player.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

@Composable
fun WelcomeScreen(vm: MainViewModel, onScan: () -> Unit, onSkip: () -> Unit) {
    val restore = rememberRestore(vm)
    Scaffold(
        snackbarHost = { MessageHost(vm) },
        // Outside what scrolls, so the choices are all there on a small screen or with large text.
        bottomBar = {
            Column(
                Modifier.navigationBarsPadding().padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MainButton("Yes, show me what's there", onScan, Modifier.fillMaxWidth(), EarshotIcons.Scan)
                QuietButton("No, I'll add music myself", onSkip, Modifier.fillMaxWidth(), EarshotIcons.File)
                TextButton(onClick = restore, modifier = Modifier.fillMaxWidth()) {
                    Text("Restore from a backup", textAlign = TextAlign.Center)
                }
            }
        },
    ) { pad ->
        BoxWithConstraints(Modifier.padding(pad)) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            ) {
                // The question matters more than the picture.
                if (this@BoxWithConstraints.maxHeight >= 440.dp) {
                    CoverArt(null, size = 128.dp, corner = 28.dp)
                    Spacer(Modifier.height(8.dp))
                }
                Text("Earshot", style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.primary)
                Text(
                    "Your music, on your phone. No internet, no accounts, no ads.",
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.height(8.dp))
                Text("Scan your phone for music?", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Earshot will list the folders that have audio in them. Nothing is added until you choose " +
                        "which folders to include. You can scan later from Settings, or add files by hand.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** What's ticked: the suggestion with the user's changes, but only what's [offered]. */
internal fun ticks(suggested: Set<String>, changes: Map<String, Boolean>, offered: Set<String>): Set<String> =
    offered.filterTo(HashSet()) { changes[it] ?: (it in suggested) }

/** Remembers what the user has just ticked or unticked. */
internal fun MainViewModel.Ticks.change(before: Set<String>, now: Set<String>) {
    changes = changes + (now - before).associateWith { true } + (before - now).associateWith { false }
}

/** Starts from the suggestion each time a screen with ticks is opened, but not when the phone is turned. */
@Composable
internal fun ForgetTicksFromLastTime(ticks: MainViewModel.Ticks) {
    var opened by rememberSaveable { mutableStateOf(false) }
    if (!opened) {
        remember { true.also { ticks.changes = emptyMap() } }
        SideEffect { opened = true }
    }
}

/** Lists folders with audio in them. Imports only what the user turns on. [onSkip] is for the first run. */
@Composable
fun FolderPickerScreen(vm: MainViewModel, onCancel: () -> Unit, onDone: () -> Unit, onSkip: (() -> Unit)? = null) {
    val permission = rememberAudioPermission(onGranted = vm::scan)
    val scope = rememberCoroutineScope()
    val hasChosenFolders by vm.hasChosenFolders.collectAsStateWithLifecycle()
    var removedCount by remember { mutableIntStateOf(0) }
    val folders = vm.folders
    val skipShort by vm.skipShortClips.collectAsStateWithLifecycle()
    ForgetTicksFromLastTime(vm.folderTicks)
    val included = remember(folders) { folders.orEmpty().filter { it.included }.mapTo(HashSet()) { it.path } }
    val chosen = remember(folders, vm.folderTicks.changes) {
        ticks(included, vm.folderTicks.changes, folders.orEmpty().mapTo(HashSet()) { it.path })
    }
    val songCount = folders.orEmpty()
        .filter { it.path in chosen }
        .sumOf { if (skipShort) it.count - it.shortCount else it.count }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (onSkip == null) "Music folders" else "Set up your library") },
                navigationIcon = { BackButton(onCancel) },
            )
        },
        snackbarHost = { MessageHost(vm) },
        bottomBar = {
            if (!permission.denied && !folders.isNullOrEmpty()) {
                Column(
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).navigationBarsPadding().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MainButton(
                        when {
                            vm.importing -> "Importing…"
                            hasChosenFolders -> "Use these folders, ${songCount(songCount)}"
                            else -> "Import ${songCount(songCount)}"
                        },
                        onClick = {
                            scope.launch {
                                removedCount = vm.countRemovedBy(chosen)
                                if (removedCount == 0) vm.importFolders(chosen, onDone)
                            }
                        },
                        enabled = (songCount > 0 || hasChosenFolders) && !vm.importing,
                        icon = EarshotIcons.Scan,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (onSkip != null) {
                        QuietButton("Skip, I'll add files myself", onSkip, Modifier.fillMaxWidth(), EarshotIcons.File)
                    }
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when {
                permission.denied -> PermissionDenied(permission)
                vm.scanning || folders == null -> Column(
                    Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator()
                    Text("Looking for audio on this phone…")
                }
                folders.isEmpty() -> Text(
                    "No audio files found on this phone. You can still add files by hand from the library.",
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                )
                else -> LazyColumn {
                    item {
                        Text(
                            if (hasChosenFolders) {
                                "Turn on the folders to have in your library. Turning one off takes its songs out."
                            } else {
                                (if (onSkip == null) "" else "Step 2 of 2. ") +
                                    "Nothing has been added yet. Pick the folders you want, then import."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                    item { SectionLabel("Audio found in these folders") }
                    items(folders, key = { it.path }) { folder ->
                        val ticked = folder.path in chosen
                        ListItem(
                            checked = ticked,
                            onCheckedChange = { on -> vm.folderTicks.change(chosen, if (on) chosen + folder.path else chosen - folder.path) },
                            supportingContent = {
                                val note = if (folder.likelyNotMusic) " · looks like recordings or sounds" else ""
                                Text((if (folder.count == 1) "1 file" else "%,d files".format(folder.count)) + note)
                            },
                            leadingContent = { Icon(EarshotIcons.Folder, contentDescription = null) },
                            colors = plainRow(),
                            trailingContent = { EarshotSwitch(ticked) },
                        ) { Text(folder.path) }
                    }
                    item {
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                        ListItem(
                            checked = skipShort,
                            onCheckedChange = vm::setSkipShortClips,
                            supportingContent = { Text("Leaves out voice notes, ringtones and other short sounds") },
                            leadingContent = { Icon(EarshotIcons.Clock, contentDescription = null) },
                            trailingContent = { EarshotSwitch(skipShort) },
                            colors = plainRow(),
                        ) { Text("Skip clips under 30 seconds") }
                    }
                }
            }
        }
    }

    if (removedCount > 0) {
        ConfirmDialog(
            title = "Take ${songCount(removedCount)} out of your library?",
            text = "They're in folders you turned off, or are clips you've chosen to skip. They'll also leave " +
                "your playlists. The files stay on your phone, and if you add these songs again they'll be back in place, " +
                "with their notes, lyrics and everything else.",
            confirm = "Take out",
            onConfirm = { vm.importFolders(chosen, onDone) },
            onDismiss = { removedCount = 0 },
        )
    }
}

/** Whether Earshot may read audio files, and a way to ask again. */
class AudioPermissionState(val denied: Boolean, val ask: () -> Unit)

/** Asks for access to audio when the screen opens. Calls [onGranted] once it's allowed. */
@Composable
fun rememberAudioPermission(onGranted: () -> Unit): AudioPermissionState {
    val context = LocalContext.current
    var denied by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) onGranted() else denied = true
    }
    LaunchedEffect(Unit) {
        if (AudioPermission.granted(context)) onGranted() else launcher.launch(AudioPermission.name)
    }
    return AudioPermissionState(denied) {
        denied = false
        launcher.launch(AudioPermission.name)
    }
}

@Composable
fun PermissionDenied(permission: AudioPermissionState) {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Text("Earshot needs permission to see your music", style = MaterialTheme.typography.titleLarge)
        Text(
            "It only reads audio files, and it can't send anything anywhere because it has no internet " +
                "permission. You can also skip scanning and pick files by hand.",
        )
        MainButton("Ask again", permission.ask, Modifier.fillMaxWidth())
        QuietButton(
            "Open app settings",
            onClick = {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                        .setData(Uri.fromParts("package", context.packageName, null)),
                )
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
