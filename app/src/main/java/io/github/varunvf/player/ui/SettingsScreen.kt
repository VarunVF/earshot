@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.varunvf.player.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.BuildConfig
import io.github.varunvf.player.playback.GainMode
import io.github.varunvf.player.playback.HeadsetButton
import io.github.varunvf.player.playback.Pedal
import io.github.varunvf.player.playback.PedalAction
import java.time.LocalDate
import java.util.Locale

@Composable
fun SettingsScreen(
    vm: MainViewModel,
    bottomBar: @Composable () -> Unit,
    onScan: () -> Unit,
    onChooseFolders: () -> Unit,
    onOpenEqualiser: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenIntro: () -> Unit,
    onOpenRemoved: () -> Unit,
) {
    val context = LocalContext.current
    val skipShort by vm.skipShortClips.collectAsStateWithLifecycle()
    val checkOnOpen by vm.checkOnOpen.collectAsStateWithLifecycle()
    val hasChosenFolders by vm.hasChosenFolders.collectAsStateWithLifecycle()
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    val removed by vm.removedTracks.collectAsStateWithLifecycle()
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.addFiles(uris)
    }
    val addFolder = rememberAddFolder(vm)
    val wallpaperColours by vm.wallpaperColours.collectAsStateWithLifecycle()
    val equaliser by vm.equaliser.collectAsStateWithLifecycle()
    val stagePlaysOn by vm.stagePlaysOn.collectAsStateWithLifecycle()
    val gainMode by vm.gainMode.collectAsStateWithLifecycle()
    val resumeFrom by vm.resumeFromMinutes.collectAsStateWithLifecycle()
    val pickLyrics = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) vm.addLyricsFolder(tree)
    }
    val saveBackup = rememberLauncherForActivityResult(
        // A plain type, so the system picker doesn't add an ending of its own.
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri -> if (uri != null) vm.backUp(uri) }
    val restore = rememberRestore(vm)

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Settings", style = MaterialTheme.typography.headlineMedium) })
        },
        bottomBar = bottomBar,
        snackbarHost = { MessageHost(vm) },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState())) {
            SectionLabel("Listening")
            ListItem(
                onClick = onOpenStats,
                supportingContent = { Text("What you've played most, by week, month or year") },
            ) { Text("Listening stats") }

            SectionLabel("Library")
            ListItem(
                onClick = onScan,
                supportingContent = {
                    Text("${songCount(tracks.size)} now. Nothing is added without asking.")
                },
            ) { Text(if (hasChosenFolders) "Look for new music" else "Scan for music") }
            if (hasChosenFolders) {
                ListItem(
                    checked = checkOnOpen,
                    onCheckedChange = vm::setCheckOnOpen,
                    supportingContent = { Text("Tells you about new audio files so you can review them") },
                    trailingContent = { EarshotSwitch(checkOnOpen) },
                    colors = plainRow(),
                ) { Text("Look for new music when Earshot opens") }
                ListItem(
                    onClick = onChooseFolders,
                    supportingContent = { Text("Change which folders are in your library") },
                ) { Text("Choose folders") }
            }
            ListItem(
                onClick = { pickFiles.launch(arrayOf("audio/*")) },
                supportingContent = { Text("Pick audio files from anywhere on your phone") },
            ) { Text("Add individual files") }
            ListItem(
                onClick = addFolder,
                supportingContent = { Text("Works for folders that scanning misses, such as ones hidden from other apps") },
            ) { Text("Add a folder") }
            if (removed.isNotEmpty()) {
                ListItem(
                    onClick = onOpenRemoved,
                    supportingContent = { Text("${songCount(removed.size)}. Bring back any you miss") },
                ) { Text("Removed songs") }
            }
            ListItem(
                checked = skipShort,
                onCheckedChange = vm::setSkipShortClips,
                supportingContent = { Text("When scanning, leave out voice notes, ringtones and other short sounds") },
                trailingContent = { EarshotSwitch(skipShort) },
                colors = plainRow(),
            ) { Text("Skip clips under 30 seconds") }

            // Older versions of Android don't take colours from the wallpaper.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SectionLabel("Look")
                ListItem(
                    checked = wallpaperColours,
                    onCheckedChange = vm::setWallpaperColours,
                    supportingContent = { Text("Instead of Earshot's coral and lilac") },
                    trailingContent = { EarshotSwitch(wallpaperColours) },
                    colors = plainRow(),
                ) { Text("Use my wallpaper's colours") }
            }

            SectionLabel("Playback")
            ListItem(
                onClick = onOpenEqualiser,
                supportingContent = { Text(if (equaliser?.on == true) "On" else "Off") },
            ) { Text("Equaliser") }
            SettingChoice(
                title = "Even out loudness",
                about = "Uses ReplayGain tags. Songs without them play as they are",
                current = gainMode,
                options = GainMode.entries,
                label = GainMode::label,
                onPick = vm::setGainMode,
            )
            SettingChoice(
                title = "Carry on long songs where they stopped",
                about = "For mixes, live sets and audiobooks",
                current = resumeFrom,
                options = listOf(0, 10, 20, 30, 60),
                label = { if (it == 0) "Off" else "$it minutes or longer" },
                onPick = vm::setResumeFromMinutes,
            )

            SectionLabel("Stage mode")
            for (pedal in Pedal.entries) {
                val action by vm.pedalAction(pedal).collectAsStateWithLifecycle()
                SettingChoice(
                    title = pedal.label,
                    about = null,
                    current = action,
                    options = PedalAction.entries,
                    label = PedalAction::label,
                    onPick = { vm.setPedalAction(pedal, it) },
                )
            }
            for (button in HeadsetButton.entries) {
                val action by vm.headsetAction(button).collectAsStateWithLifecycle()
                SettingChoice(
                    title = "Headset: ${button.label.lowercase()}",
                    about = null,
                    current = action,
                    options = PedalAction.entries,
                    label = PedalAction::label,
                    onPick = { vm.setHeadsetAction(button, it) },
                )
            }
            ListItem(
                checked = stagePlaysOn,
                onCheckedChange = vm::setStagePlaysOn,
                supportingContent = { Text("Otherwise stage mode waits for you after each song") },
                trailingContent = { EarshotSwitch(stagePlaysOn) },
                colors = plainRow(),
            ) { Text("Go straight on to the next song") }

            SectionLabel("Lyrics")
            ListItem(
                onClick = { pickLyrics.launch(null) },
                supportingContent = { Text("Pick a folder of .lrc files. Each is matched to the song with the same file name") },
            ) { Text("Add lyrics files") }

            SectionLabel("Backup")
            ListItem(
                onClick = { saveBackup.launch("earshot-${LocalDate.now()}.backup") },
                supportingContent = {
                    Text("Saves playlists, notes, lyrics, favourites, listening stats and settings to one file. Your music isn't included")
                },
            ) { Text("Back up") }
            ListItem(
                onClick = restore,
                supportingContent = { Text("Adds what's in a backup to your library. Nothing is removed") },
            ) { Text("Restore") }

            SectionLabel("Background playback")
            ListItem(
                onClick = { openBatterySettings(context) },
                supportingContent = { Text(batteryAdvice()) },
            ) { Text("Battery settings") }

            SectionLabel("About")
            ListItem(
                onClick = onOpenIntro,
                supportingContent = { Text("A quick look at the main features, and where to find them") },
            ) { Text("What Earshot can do") }
            ListItem(
                supportingContent = {
                    Text(
                        "Free and open source under GPL-3.0. Earshot has no internet permission, " +
                            "so Android won't let it go online.",
                    )
                },
            ) { Text("Earshot ${BuildConfig.VERSION_NAME}") }
        }
    }
}

/** Lets the user pick a folder of music, even one that Android's own index leaves out. */
@Composable
fun rememberAddFolder(vm: MainViewModel): () -> Unit {
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) vm.addFolder(tree)
    }
    return { pick.launch(null) }
}

/** Lets the user pick a backup to restore. */
@Composable
fun rememberRestore(vm: MainViewModel): () -> Unit {
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.restore(uri)
    }
    return { pick.launch(arrayOf("*/*")) }
}

/** A setting with a few choices, picked from a dialog. */
@Composable
fun <T> SettingChoice(
    title: String,
    about: String?,
    current: T,
    options: List<T>,
    label: (T) -> String,
    onPick: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    ListItem(
        onClick = { open = true },
        supportingContent = { Text(listOfNotNull(label(current), about).joinToString(". ")) },
    ) { Text(title) }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(title) },
            text = {
                Column {
                    for (option in options) {
                        ListItem(
                            selected = option == current,
                            onClick = { open = false; onPick(option) },
                            leadingContent = { RadioButton(selected = option == current, onClick = null) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        ) { Text(label(option)) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text("Cancel") } },
        )
    }
}

/**
 * Some phone makers stop media apps in the background even when they show a media notification.
 * Menu names differ between versions, so this is guidance rather than exact steps.
 */
private fun batteryAdvice(): String {
    val base = "If music stops when the screen is off, set Earshot's battery use to Unrestricted."
    val brand = when (Build.MANUFACTURER.lowercase(Locale.ROOT)) {
        "xiaomi", "redmi", "poco" ->
            " On Xiaomi phones, also open Settings › Apps › Earshot, turn on Autostart, and set Battery saver to No restrictions."
        "samsung" ->
            " On Samsung phones, also add Earshot to Settings › Battery › Background usage limits › Never sleeping apps."
        "oneplus", "oppo", "realme" ->
            " Also open Settings › Apps › Earshot › Battery and allow background activity."
        "huawei", "honor" ->
            " Also open Settings › Battery › App launch and set Earshot to manage manually, with every option on."
        else -> ""
    }
    return base + brand
}

private fun openBatterySettings(context: Context) {
    val intents = listOf(
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.fromParts("package", context.packageName, null)),
    )
    for (intent in intents) {
        try {
            context.startActivity(intent)
            return
        } catch (_: ActivityNotFoundException) {
            // Try the next screen.
        }
    }
}
