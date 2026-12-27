package io.github.varunvf.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.varunvf.player.data.Practice
import io.github.varunvf.player.playback.PracticeController
import kotlin.math.roundToInt

/** The speed on a button, which opens the usual ones to pick from. [now] is what the speed trainer has got to. If all there is is a metronome, it's
 * shown by its tempo, which is [bpm] at full speed. */
@Composable
fun SpeedPicker(practice: Practice, now: Int, bpm: Int? = null, change: ((Practice) -> Practice) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    var typing by rememberSaveable { mutableStateOf(false) }
    val colours = MaterialTheme.colorScheme
    val shown = if (bpm == null) "$now%" else "${(bpm * now / 100f).roundToInt()} bpm"
    val set = { speed: Int -> change { it.copy(speed = speed) } }
    Box {
        Row(
            Modifier
                .heightIn(min = 40.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(colours.surfaceContainerHighest)
                .clickable(onClickLabel = "Change the speed", role = Role.Button) { open = true }
                .semantics { contentDescription = "Speed, $shown" }
                .padding(start = 14.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(shown, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            Icon(EarshotIcons.Down, contentDescription = null, Modifier.size(18.dp), tint = colours.onSurfaceVariant)
        }
        DropdownMenu(open, onDismissRequest = { open = false }, shape = RoundedCornerShape(24.dp), containerColor = colours.surfaceContainerHigh) {
            Column(Modifier.width(272.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text((if (practice.trainer) "Speed to start from" else "Speed") + if (bpm == null) "" else ", from $bpm bpm", style = MaterialTheme.typography.titleSmall)
                for (row in USUAL_SPEEDS.chunked(3)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (speed in row) {
                            val on = speed == practice.speed
                            Box(
                                Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(24.dp))
                                    .background(if (on) colours.primary else colours.surfaceContainerHighest)
                                    .selectable(on, role = Role.RadioButton) {
                                        open = false
                                        set(speed)
                                    },
                                contentAlignment = Alignment.Center,
                            ) { Text("$speed%", style = MaterialTheme.typography.labelLarge, color = if (on) colours.onPrimary else colours.onSurface, maxLines = 1) }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    StepButton("Speed", more = false, enabled = practice.speed > PracticeController.SPEEDS.first) { set(practice.speed - SPEED_STEP) }
                    TypedValue("Type the speed", "${practice.speed}%", Modifier.widthIn(min = 88.dp)) {
                        open = false
                        typing = true
                    }
                    StepButton("Speed", more = true, enabled = practice.speed < PracticeController.SPEEDS.last) { set(practice.speed + SPEED_STEP) }
                }
            }
        }
    }
    if (typing) NumberDialog("Speed", practice.speed, PracticeController.SPEEDS, "%", set) { typing = false }
}

private val USUAL_SPEEDS = listOf(50, 60, 70, 80, 90, 100)
private const val SPEED_STEP = 5
