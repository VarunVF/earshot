package io.github.varunvf.player.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.varunvf.player.data.SongTuning
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.tuner.Instrument
import io.github.varunvf.player.tuner.Notes
import io.github.varunvf.player.tuner.Tuning

/** Shows a song's tuning and capo, or offers to add them. */
@Composable
fun SongTuningButton(tuning: SongTuning?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colours = MaterialTheme.colorScheme
    Row(
        modifier.clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "Change", role = Role.Button, onClick = onClick).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(EarshotIcons.Tuner, contentDescription = null, Modifier.size(20.dp), tint = if (tuning == null) colours.onSurfaceVariant else colours.secondary)
        Text(
            tuning?.toString() ?: "Add a tuning or capo",
            style = MaterialTheme.typography.titleSmall,
            color = if (tuning == null) colours.onSurfaceVariant else colours.secondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun SongTuningDialog(vm: MainViewModel, track: Track, saved: SongTuning?, onDismiss: () -> Unit) {
    var strings by rememberSaveable { mutableStateOf(saved?.strings) }
    var capo by rememberSaveable { mutableIntStateOf(saved?.capo ?: 0) }
    val tuning = Tuning.read(strings)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tuning and capo") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("For ${track.title}. Shown in Practice and Stage mode.")
                TuningPicker(tuning, { strings = it?.toString() }, none = "Not set")
                Stepper("Capo", capo, SongTuning.CAPOS, { capo += it }, { capo = it }, if (capo == 0) "None" else "Fret $capo")
            }
        },
        confirmButton = {
            TextButton(onClick = {
                vm.setSongTuning(SongTuning(track.id, strings, capo))
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * Picks a tuning by name, or string by string, from those for the same instrument. With [none], it can also be left out,
 * which that stands for, and the instrument is picked here too.
 */
@Composable
fun TuningPicker(tuning: Tuning?, onPick: (Tuning?) -> Unit, none: String? = null) {
    var chosen by rememberSaveable { mutableStateOf(Instrument.Guitar) }
    val instrument = tuning?.instrument ?: chosen
    var custom by rememberSaveable(instrument) { mutableStateOf(false) }
    val names = instrument.presets.map { it.name to it.tuning }
    val named = names.any { it.second == tuning }
    Column {
        if (none != null) {
            ChipRow(Instrument.entries, instrument, { it.name }, {
                chosen = it
                if (tuning != null && it != instrument) onPick(it.presets.first().tuning)
            }, edge = 0.dp)
        }
        Choice(
            "Tuning",
            if (custom && named) "Custom" else tuning?.name ?: none.orEmpty(),
            listOfNotNull(none?.let { Triple(it, null) { custom = false; onPick(null) } }) +
                names.map { (name, preset) -> Triple(name, preset.names.joinToString(" ")) { custom = false; onPick(preset) } } +
                Triple("Custom", "Set each string") { custom = true; if (tuning == null) onPick(instrument.presets.first().tuning) },
        )
        if (tuning != null && (custom || !named)) {
            tuning.strings.forEachIndexed { i, note ->
                val number = tuning.strings.size - i
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("String $number", Modifier.weight(1f))
                    StepButton("String $number", more = false, enabled = note > Tuning.STRING_NOTES.first) { onPick(tuning.with(i, note - 1)) }
                    Text(Notes.name(note) + Notes.octave(note), Modifier.size(width = 48.dp, height = 24.dp), textAlign = TextAlign.Center)
                    StepButton("String $number", more = true, enabled = note < Tuning.STRING_NOTES.last) { onPick(tuning.with(i, note + 1)) }
                }
            }
        }
    }
}

/** A setting that opens a menu. Each option has a name, something about it if that helps, and what picking it does. */
@Composable
fun Choice(label: String, picked: String, options: List<Triple<String, String?, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClickLabel = "Change", role = Role.DropdownList) { open = true }
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(label)
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            // Only as wide as what's picked, because the menu opens beside it.
            Box {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        picked,
                        Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(EarshotIcons.Down, contentDescription = null, tint = quiet)
                }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    options.forEachIndexed { i, (name, about, pick) ->
                        if (i > 0 && name == "Custom") HorizontalDivider()
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(name)
                                    if (about != null) Text(about, style = MaterialTheme.typography.bodySmall, color = quiet)
                                }
                            },
                            onClick = { open = false; pick() },
                        )
                    }
                }
            }
        }
    }
}
