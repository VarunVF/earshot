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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.BuildConfig
import java.util.Locale

@Composable
fun SettingsScreen(vm: MainViewModel, onBack: () -> Unit, onScan: () -> Unit) {
    val context = LocalContext.current
    val skipShort by vm.skipShortClips.collectAsStateWithLifecycle()
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.addFiles(uris)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState())) {
            Section("Library")
            ListItem(
                headlineContent = { Text("Scan for music") },
                supportingContent = {
                    Text("${tracks.size} songs now. Choose which folders to include; nothing is added without asking.")
                },
                modifier = Modifier.clickable(onClick = onScan),
            )
            ListItem(
                headlineContent = { Text("Add individual files") },
                supportingContent = { Text("Pick audio files from anywhere on your phone") },
                modifier = Modifier.clickable { pickFiles.launch(arrayOf("audio/*")) },
            )
            ListItem(
                headlineContent = { Text("Skip clips under 30 seconds") },
                supportingContent = { Text("When scanning, leave out voice notes, ringtones and other short sounds") },
                trailingContent = { Switch(checked = skipShort, onCheckedChange = vm::setSkipShortClips) },
            )

            Section("Background playback")
            ListItem(
                headlineContent = { Text("Battery settings") },
                supportingContent = { Text(batteryAdvice()) },
                modifier = Modifier.clickable { openBatterySettings(context) },
            )

            Section("About")
            ListItem(
                headlineContent = { Text("Earshot ${BuildConfig.VERSION_NAME}") },
                supportingContent = {
                    Text(
                        "Free and open source under GPL-3.0. Earshot has no internet permission, " +
                            "so Android won't let it go online.",
                    )
                },
            )
        }
    }
}

@Composable
private fun Section(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 4.dp),
    )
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
