@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.varunvf.player.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.playback.EqualiserCurve
import kotlin.math.roundToInt

@Composable
fun EqualiserScreen(vm: MainViewModel, onBack: () -> Unit) {
    val saved by vm.equaliser.collectAsStateWithLifecycle()
    val available by vm.equaliserAvailable.collectAsStateWithLifecycle()
    // Follows the finger while a slider moves, before it's saved.
    var moving by remember { mutableStateOf<EqualiserCurve?>(null) }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Equaliser") }, navigationIcon = { BackButton(onBack) }) },
        snackbarHost = { MessageHost(vm) },
    ) { pad ->
        val settings = saved ?: return@Scaffold
        val curve = moving ?: settings.curve
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState())) {
            if (available == false) {
                Text(
                    "This phone doesn't have an equaliser that apps can use.",
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(16.dp),
                )
            }
            ListItem(
                checked = settings.on,
                onCheckedChange = { vm.setEqualiser(settings.copy(on = it)) },
                trailingContent = { Switch(checked = settings.on, onCheckedChange = null) },
            ) { Text("Use the equaliser") }
            FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((name, preset) in EqualiserCurve.presets) {
                    FilterChip(
                        selected = curve == preset,
                        onClick = {
                            moving = null
                            vm.setEqualiser(settings.copy(on = true, curve = preset))
                        },
                        label = { Text(name) },
                    )
                }
            }
            Column(Modifier.padding(16.dp)) {
                EqualiserCurve.POINTS.forEachIndexed { i, hz ->
                    val label = if (hz < 1000) "${hz.toInt()} Hz" else "${(hz / 100).roundToInt() / 10f} kHz".replace(".0", "")
                    val level = curve.levels[i]
                    val shown = "%+d dB".format(level.roundToInt()).replace("+0", "0")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(label, Modifier.width(72.dp))
                        Slider(
                            value = level,
                            onValueChange = {
                                moving = curve.with(i, it.roundToInt().toFloat())
                                vm.setEqualiser(settings.copy(on = true, curve = curve.with(i, it.roundToInt().toFloat())), keep = false)
                            },
                            onValueChangeFinished = {
                                moving?.let { vm.setEqualiser(settings.copy(on = true, curve = it)) }
                            },
                            valueRange = -EqualiserCurve.MAX_DB..EqualiserCurve.MAX_DB,
                            modifier = Modifier.weight(1f).semantics {
                                contentDescription = label
                                stateDescription = shown
                            },
                        )
                        Text(shown, Modifier.width(64.dp).padding(start = 12.dp))
                    }
                }
            }
        }
    }
}
