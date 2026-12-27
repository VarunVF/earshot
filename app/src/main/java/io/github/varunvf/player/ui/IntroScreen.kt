@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.varunvf.player.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

private class Feature(val icon: ImageVector, val name: String, val about: String)

/** What's easy to miss, and where it is. */
private val features = listOf(
    Feature(EarshotIcons.Practice, "Practise a song", "Loop a part, slow it down or change its key. Tap Practice while a song is open."),
    Feature(EarshotIcons.Tuner, "Tuner and metronome", "Tune any instrument, or a guitar string by string. Tap the tuning fork or the metronome in the library."),
    Feature(EarshotIcons.Note, "Notes and lyrics", "Write a note on a song, or on a moment in it. Type or paste lyrics, and tap along once to make them follow the song."),
    Feature(EarshotIcons.Stage, "Stage mode", "Turn a playlist you made into a setlist in large type, worked by a foot pedal if you have one."),
    Feature(EarshotIcons.Smart, "Playlists that fill themselves", "Most played, not heard lately, or rules you set."),
    Feature(EarshotIcons.Queue, "Several queues", "Set a queue aside to play something else, and come back to it later."),
    Feature(EarshotIcons.Clock, "Listening stats", "See what you've played most, in Settings. Earshot never sends it anywhere."),
)

/** A short look at what Earshot can do. Shown first in setup, with [onContinue], and from Settings, with [onBack]. */
@Composable
fun IntroScreen(onBack: (() -> Unit)? = null, onContinue: (() -> Unit)? = null) {
    Scaffold(
        topBar = {
            if (onBack != null) TopAppBar(title = { Text("What Earshot can do") }, navigationIcon = { BackButton(onBack) })
        },
        bottomBar = {
            if (onContinue != null) {
                MainButton("Continue", onContinue, Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 16.dp))
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState())) {
            if (onBack == null) {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 40.dp, bottom = 16.dp)) {
                    Text("Welcome to Earshot", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "A music player for listening, and for playing along.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            for (feature in features) {
                ListItem(
                    supportingContent = { Text(feature.about) },
                    leadingContent = { IconTile(feature.icon) },
                    colors = plainRow(),
                ) { Text(feature.name, style = MaterialTheme.typography.titleMedium) }
            }
        }
    }
}
