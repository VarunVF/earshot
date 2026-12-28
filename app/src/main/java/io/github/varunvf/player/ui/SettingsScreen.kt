@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.varunvf.player.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.BuildConfig
import io.github.varunvf.player.data.AutoBackup
import io.github.varunvf.player.data.BackupProblem
import io.github.varunvf.player.data.BackupRepository
import io.github.varunvf.player.data.SettingsStore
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
        ActivityResultContracts.CreateDocument(BackupRepository.MIME_TYPE),
    ) { uri -> if (uri != null) vm.backUp(uri) }
    val restore = rememberRestore(vm)

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Settings", style = MaterialTheme.typography.headlineMedium) })
        },
        bottomBar = bottomBar,
        snackbarHost = { MessageHost(vm) },
    ) { pad ->
        Column(
            Modifier
                .padding(pad)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                // Room to scroll the last row clear of what's playing.
                .padding(bottom = 32.dp),
        ) {
            SectionLabel("Listening")
            SettingRow(
                EarshotIcons.Stats,
                "Listening stats",
                "Your most played, by week, month or year",
                onOpenStats,
                opens = true,
            )

            SettingSection("Library")
            SettingRow(
                EarshotIcons.Search,
                if (hasChosenFolders) "Scan for new music" else "Scan for music",
                when (vm.newFilesFound) {
                    0 -> "You choose what gets added"
                    1 -> "1 new track ready to review"
                    else -> "${vm.newFilesFound} new tracks ready to review"
                },
                onScan,
                opens = true,
                badge = vm.newFilesFound,
            )
            if (hasChosenFolders) {
                SettingSwitch(
                    EarshotIcons.Refresh,
                    "Auto-scan on launch",
                    "Notify when new audio files are found",
                    checkOnOpen,
                    vm::setCheckOnOpen,
                )
                SettingRow(
                    EarshotIcons.Folder,
                    "Music folders",
                    "Select or add folders to your library",
                    onChooseFolders,
                    opens = true,
                )
            }
            SettingRow(
                EarshotIcons.File,
                "Import files",
                "Select audio tracks. Files stay where they are",
                { pickFiles.launch(arrayOf("audio/*")) },
            )
            SettingRow(EarshotIcons.FolderAdd, "Add a folder", "For folders scanning misses, like hidden ones", addFolder)
            if (removed.isNotEmpty()) {
                SettingRow(
                    EarshotIcons.Removed,
                    "Removed songs",
                    "${songCount(removed.size)}. Bring back any you miss",
                    onOpenRemoved,
                    opens = true,
                )
            }
            SettingSwitch(
                EarshotIcons.Timer,
                "Skip short clips",
                "Leave out sounds under 30 seconds when scanning",
                skipShort,
                vm::setSkipShortClips,
            )

            // Older versions of Android don't take colours from the wallpaper.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SettingSection("Look")
                SettingSwitch(
                    EarshotIcons.Colour,
                    "Wallpaper colours",
                    "Instead of Earshot's coral and lilac",
                    wallpaperColours,
                    vm::setWallpaperColours,
                )
            }

            SettingSection("Playback")
            SettingRow(
                EarshotIcons.Equaliser,
                "Equaliser",
                if (equaliser?.on == true) "On" else "Off",
                onOpenEqualiser,
                opens = true,
            )
            SettingChoice(
                icon = EarshotIcons.Volume,
                title = "Even out loudness",
                about = "For songs with ReplayGain tags",
                current = gainMode,
                options = GainMode.entries,
                label = GainMode::label,
                onPick = vm::setGainMode,
            )
            SettingChoice(
                icon = EarshotIcons.Clock,
                title = "Resume long songs",
                about = "For mixes, live sets and audiobooks",
                current = resumeFrom,
                options = SettingsStore.RESUME_FROM_MINUTES,
                label = { if (it == 0) "Off" else "$it minutes or longer" },
                onPick = vm::setResumeFromMinutes,
            )

            SettingSection("Stage mode")
            for (pedal in Pedal.entries) {
                val action by vm.pedalAction(pedal).collectAsStateWithLifecycle()
                SettingChoice(
                    icon = EarshotIcons.Pedal,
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
                    icon = EarshotIcons.Headset,
                    title = "Headset: ${button.label.lowercase()}",
                    about = null,
                    current = action,
                    options = PedalAction.entries,
                    label = PedalAction::label,
                    onPick = { vm.setHeadsetAction(button, it) },
                )
            }
            SettingSwitch(
                EarshotIcons.Next,
                "Go straight to the next song",
                "Otherwise stage mode waits after each song",
                stagePlaysOn,
                vm::setStagePlaysOn,
            )

            SettingSection("Lyrics")
            SettingRow(
                EarshotIcons.Lyrics,
                "Add lyrics files",
                "Pick a folder of .lrc files named the same as your songs",
                { pickLyrics.launch(null) },
            )

            SettingSection("Backup")
            AutoBackupSettings(vm)
            SettingRow(
                EarshotIcons.Save,
                "Back up",
                "Save playlists, notes, lyrics, favourites, stats and settings to one file. Music isn't included",
                { saveBackup.launch("earshot-${LocalDate.now()}.backup") },
            )
            ShareBackup(vm)
            SettingRow(EarshotIcons.Restore, "Restore", "Adds what's in a backup. Nothing is removed", restore)

            val leftOut by produceState(0) { value = vm.scoresLeftOut() }
            if (leftOut > 0) {
                ListItem(
                    leadingContent = { Icon(EarshotIcons.Info, contentDescription = null) },
                    supportingContent = {
                        Text("Backups hold PDFs, and pictures for a song, of up to 10 MB each, and 50 MB in all. Page turns always go in, so keep a copy of the rest to add again.")
                    },
                ) { Text(if (leftOut == 1) "1 score is too big for backups" else "$leftOut scores are too big for backups") }
            }

            SettingSection("Background playback")
            SettingRow(EarshotIcons.Battery, "Battery settings", batteryAdvice(), { openBatterySettings(context) }, opens = true)

            SettingSection("About")
            SettingRow(EarshotIcons.Smart, "What Earshot can do", "A quick look at the main features", onOpenIntro, opens = true)
            ListItem(
                leadingContent = { Icon(EarshotIcons.Info, contentDescription = null) },
                supportingContent = {
                    Text(
                        "Free and open source under GPL-3.0. Earshot has no internet permission, " +
                            "so Android won't let it go online.",
                    )
                },
            ) { Text("Earshot ${BuildConfig.VERSION_NAME}") }
            SettingRow(
                EarshotIcons.Added,
                "Latest release",
                "See what's new and download it from GitHub, in your browser",
                { openWebPage(context, vm, LATEST_RELEASE) },
                opens = true,
            )
            SettingRow(
                EarshotIcons.Code,
                "Source code",
                "Earshot's page on GitHub, in your browser",
                { openWebPage(context, vm, SOURCE_CODE) },
                opens = true,
            )
            ListItem(
                leadingContent = { Icon(EarshotIcons.Note, contentDescription = null) },
                supportingContent = {
                    Text(
                        "alphaTab, under MPL-2.0 (github.com/CoderLine/alphaTab), with instruments from GeneralUser GS by " +
                            "S. Christian Collins and music symbols from Bravura.",
                    )
                },
            ) { Text("Tabs and scores") }
        }
    }
}

/** Backups that save themselves to a folder: where, when the last one was, and what's wrong if one failed. */
@Composable
private fun AutoBackupSettings(vm: MainViewModel) {
    val state by vm.autoBackup.collectAsStateWithLifecycle()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folder ->
        if (folder != null) vm.setAutoBackupFolder(folder)
    }
    val pickFolder = { pick.launch(state?.folder?.let(Uri::parse) ?: AutoBackup.SUGGESTED_FOLDER) }
    val on = state
    SettingSwitch(
        EarshotIcons.Refresh,
        "Automatic backups",
        if (on == null) "Pick a folder, and Earshot saves a backup there about once a day" else "About once a day, if something has changed",
        on != null,
        { if (it) pickFolder() else vm.setAutoBackupFolder(null) },
    )
    if (on == null) return
    SettingRow(EarshotIcons.Folder, "Backup folder", "${on.folderName}. Keeps the last ${AutoBackup.KEEP}", pickFolder)
    fun ago(ms: Long): CharSequence {
        val now = System.currentTimeMillis()
        return if (now - ms < DateUtils.MINUTE_IN_MILLIS) "just now" else DateUtils.getRelativeTimeSpanString(ms, now, DateUtils.MINUTE_IN_MILLIS)
    }
    val last = on.savedAt?.let { "Last backup: ${ago(it)}" } ?: "No backup yet"
    val problem = on.problem
    when {
        vm.savingAutoBackup -> SettingRow(EarshotIcons.Clock, "Backing up…", last, {})
        problem != null -> SettingRow(
            EarshotIcons.Warning,
            "The last backup failed",
            when (problem) {
                BackupProblem.FolderGone -> "Earshot can't reach the folder. Tap to pick it again, or put the SD card back in"
                BackupProblem.StorageFull -> "There's no room left. Free up some space, then tap to try again"
                BackupProblem.Other -> "Tap to try again, or pick another folder"
            } + ". $last",
            if (problem == BackupProblem.FolderGone) pickFolder else vm::backUpNow,
            warning = true,
        )
        else -> SettingRow(
            EarshotIcons.Clock,
            last,
            if (on.checkedAt != null && on.checkedAt - (on.savedAt ?: 0) > DateUtils.HOUR_IN_MILLIS) {
                "Nothing new to save when Earshot checked ${ago(on.checkedAt)}. Tap to back up now"
            } else {
                "Tap to back up now"
            },
            vm::backUpNow,
        )
    }
}

/** Sends a new backup to another app, as Earshot can't go online itself. */
@Composable
private fun ShareBackup(vm: MainViewModel) {
    val context = LocalContext.current
    LaunchedEffect(vm.backupToShare) {
        val file = vm.backupToShare ?: return@LaunchedEffect
        vm.backupToShare = null
        val send = Intent(Intent.ACTION_SEND).setType(BackupRepository.MIME_TYPE).putExtra(Intent.EXTRA_STREAM, file)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(null, file)
        context.startActivity(Intent.createChooser(send, null))
    }
    SettingRow(EarshotIcons.Share, "Share a backup", "Send a copy off this phone, such as by email or to your cloud storage", vm::makeBackupToShare)
}

/** Starts another group of settings, with a faint line above it. */
@Composable
private fun SettingSection(label: String) {
    HorizontalDivider(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
    SectionLabel(label)
}

/**
 * A setting to tap. [opens] adds an arrow, for one that leads to another screen or a list of
 * choices rather than doing something. [badge] is how many things are waiting there. [warning] is
 * for something that has gone wrong.
 */
@Composable
private fun SettingRow(
    icon: ImageVector,
    title: String,
    about: String,
    onClick: () -> Unit,
    opens: Boolean = false,
    badge: Int = 0,
    warning: Boolean = false,
) {
    val error = MaterialTheme.colorScheme.error
    ListItem(
        onClick = onClick,
        leadingContent = { Icon(icon, contentDescription = null, tint = if (warning) error else LocalContentColor.current) },
        supportingContent = { Text(about) },
        trailingContent = if (!opens) null else ({
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (badge > 0) CountBadge(badge)
                Icon(EarshotIcons.Forward, contentDescription = null, modifier = Modifier.size(20.dp))
            }
        }),
    ) { Text(title, color = if (warning) error else Color.Unspecified) }
}

/** A number in a pill. The row's own words say what it counts, so screen readers skip it. */
@Composable
private fun CountBadge(count: Int) {
    Text(
        if (count > 99) "99+" else "$count",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onPrimary,
        modifier = Modifier
            .clearAndSetSemantics {}
            .background(MaterialTheme.colorScheme.primary, CircleShape)
            .padding(horizontal = 10.dp, vertical = 2.dp),
    )
}

@Composable
private fun SettingSwitch(icon: ImageVector, title: String, about: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        checked = checked,
        onCheckedChange = onChange,
        leadingContent = { Icon(icon, contentDescription = null) },
        supportingContent = { Text(about) },
        trailingContent = { EarshotSwitch(checked) },
        colors = plainRow(),
    ) { Text(title) }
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
private fun <T> SettingChoice(
    icon: ImageVector,
    title: String,
    about: String?,
    current: T,
    options: List<T>,
    label: (T) -> String,
    onPick: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    SettingRow(icon, title, listOfNotNull(label(current), about).joinToString(". "), { open = true }, opens = true)
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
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

private const val SOURCE_CODE = "https://github.com/VarunVF/earshot"
private const val LATEST_RELEASE = "$SOURCE_CODE/releases/latest"

/** Hands a page to the phone's browser, as Earshot can't go online itself. */
private fun openWebPage(context: Context, vm: MainViewModel, address: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address)))
    } catch (_: ActivityNotFoundException) {
        vm.message = "There's no browser to open ${address.removePrefix("https://")}"
    }
}
