@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.varunvf.player.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun WelcomeScreen(onScan: () -> Unit, onSkip: () -> Unit) {
    Scaffold { pad ->
        Column(
            modifier = Modifier
                .padding(pad)
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Spacer(Modifier.weight(1f))
            Text("Earshot", style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.primary)
            Text(
                "Your music, on your phone. No internet, no accounts, no ads.",
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(16.dp))
            Text("Scan your phone for music?", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Earshot will list the folders that have audio in them. Nothing is added until you choose " +
                    "which folders to include. You can scan later from Settings, or add files by hand.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            Button(onClick = onScan, modifier = Modifier.fillMaxWidth()) {
                Text("Yes, show me what's there")
            }
            OutlinedButton(onClick = onSkip, modifier = Modifier.fillMaxWidth()) {
                Text("No, I'll add music myself")
            }
        }
    }
}

/** Lists folders with audio in them. Imports only what the user ticks. */
@Composable
fun FolderPickerScreen(vm: MainViewModel, onCancel: () -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    var permissionDenied by remember { mutableStateOf(false) }
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) vm.scan() else permissionDenied = true
    }
    LaunchedEffect(Unit) {
        if (AudioPermission.granted(context)) vm.scan() else askPermission.launch(AudioPermission.name)
    }

    val folders = vm.folders
    val skipShort by vm.skipShortClips.collectAsStateWithLifecycle()
    var chosen by remember(folders) {
        mutableStateOf(folders.orEmpty().filter { it.included }.map { it.path }.toSet())
    }
    val songCount = folders.orEmpty()
        .filter { it.path in chosen }
        .sumOf { if (skipShort) it.count - it.shortCount else it.count }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Choose folders") },
                navigationIcon = {
                    IconButton(onClick = onCancel) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
        bottomBar = {
            if (!permissionDenied && !folders.isNullOrEmpty()) {
                Surface(tonalElevation = 3.dp) {
                    Button(
                        onClick = { vm.importFolders(chosen, onDone) },
                        enabled = songCount > 0 && !vm.importing,
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(16.dp),
                    ) {
                        Text(if (vm.importing) "Importing…" else "Import $songCount songs")
                    }
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when {
                permissionDenied -> PermissionDenied(
                    onRetry = {
                        permissionDenied = false
                        askPermission.launch(AudioPermission.name)
                    },
                    onOpenSettings = {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                .setData(Uri.fromParts("package", context.packageName, null)),
                        )
                    },
                )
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
                            "Nothing has been added yet. Tick the folders you want, then import.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                    items(folders, key = { it.path }) { folder ->
                        val ticked = folder.path in chosen
                        val toggle = { chosen = if (ticked) chosen - folder.path else chosen + folder.path }
                        ListItem(
                            headlineContent = { Text(folder.path) },
                            supportingContent = {
                                val note = if (folder.likelyNotMusic) " · looks like recordings or sounds" else ""
                                Text("${folder.count} files$note")
                            },
                            leadingContent = { Icon(Icons.Filled.Folder, contentDescription = null) },
                            trailingContent = { Checkbox(checked = ticked, onCheckedChange = { toggle() }) },
                            modifier = Modifier.clickable { toggle() },
                        )
                    }
                    item {
                        HorizontalDivider()
                        ListItem(
                            headlineContent = { Text("Skip clips under 30 seconds") },
                            supportingContent = { Text("Leaves out voice notes, ringtones and other short sounds") },
                            trailingContent = {
                                Switch(checked = skipShort, onCheckedChange = vm::setSkipShortClips)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionDenied(onRetry: () -> Unit, onOpenSettings: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Text("Earshot needs permission to see your music", style = MaterialTheme.typography.titleLarge)
        Text(
            "It only reads audio files, and it can't send anything anywhere because it has no internet " +
                "permission. You can also skip scanning and pick files by hand.",
        )
        Button(onClick = onRetry) { Text("Ask again") }
        OutlinedButton(onClick = onOpenSettings) { Text("Open app settings") }
    }
}
