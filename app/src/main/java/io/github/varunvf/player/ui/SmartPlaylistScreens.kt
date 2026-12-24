@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.varunvf.player.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.data.ReadyMade
import io.github.varunvf.player.data.SmartField
import io.github.varunvf.player.data.SmartRule
import io.github.varunvf.player.data.SmartRules
import io.github.varunvf.player.data.SongSort
import io.github.varunvf.player.data.SortOrder

@Composable
fun SmartPlaylistScreen(
    vm: MainViewModel,
    playlistId: Long,
    onBack: () -> Unit,
    onOpenPlayer: () -> Unit,
    onEdit: () -> Unit,
) {
    val readyMade = ReadyMade.withId(playlistId)
    val playlists by (if (readyMade == null) vm.smartPlaylists else vm.readyMadePlaylists).collectAsStateWithLifecycle()
    val normal by vm.playlists.collectAsStateWithLifecycle()
    val player by vm.player.state.collectAsStateWithLifecycle()
    val playlist = playlists?.firstOrNull { it.id == playlistId }
    val tracks = playlist?.tracks.orEmpty()
    val selection = rememberSelection()
    var deleting by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        topBar = {
            if (selection.isOn) {
                SelectionBar(vm, selection, tracks)
                return@Scaffold
            }
            TopAppBar(
                title = { Text(playlist?.name.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { BackButton(onBack) },
                actions = {
                    if (playlist != null) {
                        val menu = buildList {
                            if (readyMade == null) add("Edit rules" to onEdit)
                            if (tracks.isNotEmpty()) {
                                addAll(queueMenu(vm, tracks, playlist.name))
                                add("Save as normal playlist" to { vm.savePlaylistCopy(playlist.name, tracks, normal.orEmpty()) })
                            }
                            if (readyMade == null) add("Delete smart playlist" to { deleting = true })
                        }
                        if (menu.isNotEmpty()) OverflowMenu(menu)
                    }
                },
            )
        },
        bottomBar = { MiniPlayer(vm, onOpenPlayer) },
        snackbarHost = { MessageHost(vm) },
    ) { pad ->
        if (playlist == null) return@Scaffold
        LazyColumn(Modifier.padding(pad).fillMaxSize()) {
            item(key = "header") {
                Column(
                    Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(readyMade?.about ?: playlist.rules.describe(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        if (tracks.isEmpty()) (if (readyMade == null) "No songs fit these rules yet" else "No songs yet")
                        else "${songCount(tracks.size)} · ${formatListening(tracks.sumOf { it.durationMs })}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (tracks.isNotEmpty()) PlayButtons(vm, tracks, playlist.name)
                }
            }
            itemsIndexed(tracks, key = { _, t -> t.id }) { index, track ->
                TrackRow(
                    track = track,
                    isCurrent = player.mediaId == track.id.toString(),
                    onClick = { vm.player.playTracks(tracks, index, playlist.name) },
                    onFavourite = { vm.toggleFavourite(track) },
                    menu = songMenu(vm, track),
                    selection = selection,
                )
            }
        }
    }

    if (deleting && playlist != null) {
        ConfirmDialog(
            title = "Delete “${playlist.name}”?",
            text = "The songs stay in your library.",
            confirm = "Delete",
            onConfirm = {
                vm.deleteSmartPlaylist(playlistId)
                onBack()
            },
            onDismiss = { deleting = false },
        )
    }
}

private val rulesSaver = Saver<SmartRules, String>(save = { it.toJson() }, restore = SmartRules::fromJson)

/** Makes a smart playlist if [playlistId] is 0, or else changes that one. */
@Composable
fun EditSmartPlaylistScreen(vm: MainViewModel, playlistId: Long, onBack: () -> Unit) {
    val playlists by vm.smartPlaylists.collectAsStateWithLifecycle()
    val all = playlists ?: return
    val existing = all.firstOrNull { it.id == playlistId }
    var name by rememberSaveable { mutableStateOf(existing?.name.orEmpty()) }
    var rules by rememberSaveable(stateSaver = rulesSaver) {
        mutableStateOf(existing?.rules ?: SmartRules(listOf(SmartRule(SmartField.Favourite, SmartField.Favourite.ops.first()))))
    }
    val inUse = all.any { it.id != playlistId && it.name.equals(name.trim(), ignoreCase = true) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (existing == null) "New smart playlist" else "Edit rules") },
                navigationIcon = { BackButton(onBack) },
                actions = {
                    TextButton(
                        onClick = {
                            vm.saveSmartPlaylist(playlistId, name, rules)
                            onBack()
                        },
                        enabled = name.isNotBlank() && !inUse && rules.rules.all { it.isComplete },
                    ) { Text("Save") }
                },
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Name") },
                singleLine = true,
                isError = inUse,
                supportingText = if (inUse) ({ Text("You already have a smart playlist with this name") }) else null,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth(),
            )
            Text("Songs that fit", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(rules.matchAll, onClick = { rules = rules.copy(matchAll = true) }, label = { Text("Every rule") })
                FilterChip(!rules.matchAll, onClick = { rules = rules.copy(matchAll = false) }, label = { Text("Any rule") })
            }
            rules.rules.forEachIndexed { index, rule ->
                RuleCard(
                    rule,
                    onChange = { new -> rules = rules.copy(rules = rules.rules.toMutableList().also { it[index] = new }) },
                    onRemove = { rules = rules.copy(rules = rules.rules.filterIndexed { i, _ -> i != index }) },
                )
            }
            OutlinedButton(
                onClick = {
                    rules = rules.copy(rules = rules.rules + SmartRule(SmartField.Artist, SmartField.Artist.ops.first()))
                },
            ) { Text("Add a rule") }

            Text("Order", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Choice(rules.sort.by.label, SongSort.entries, SongSort::label) {
                    rules = rules.copy(sort = SortOrder(it, it.startsDescending))
                }
                TextButton(onClick = { rules = rules.copy(sort = rules.sort.copy(descending = !rules.sort.descending)) }) {
                    Text(if (rules.sort.descending) "Descending" else "Ascending")
                }
            }
            NumberSelected(
                rules.limit?.toString().orEmpty(),
                { rules = rules.copy(limit = it.filter(Char::isDigit).take(5).toIntOrNull()?.takeIf { n -> n > 0 }) },
            ) { value, onChange, entry ->
                OutlinedTextField(
                    value = value,
                    onValueChange = onChange,
                    label = { Text("Most songs to include (optional)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = entry.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun RuleCard(rule: SmartRule, onChange: (SmartRule) -> Unit, onRemove: () -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 12.dp, end = 4.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Choice(rule.field.label, SmartField.entries, SmartField::label) { field ->
                        // Keep what still makes sense for the new field.
                        val op = rule.op.takeIf { it in field.ops } ?: field.ops.first()
                        val value = rule.value.takeIf { field.isNumeric == rule.field.isNumeric }.orEmpty()
                        onChange(SmartRule(field, op, value))
                    }
                    Choice(rule.op.label, rule.field.ops, { it.label }) { onChange(rule.copy(op = it)) }
                }
                IconButton(onClick = onRemove) { Icon(Icons.Filled.Close, contentDescription = "Remove this rule") }
            }
            if (rule.op.needsValue) {
                val number = rule.field.isNumeric
                NumberSelected(
                    rule.value,
                    { onChange(rule.copy(value = if (number) it.filter(Char::isDigit).take(6) else it)) },
                    on = number,
                ) { value, onTyped, entry ->
                    OutlinedTextField(
                        value = value,
                        onValueChange = onTyped,
                        label = { Text(rule.field.unit?.replaceFirstChar { it.uppercase() } ?: if (number) "Number" else "Text") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Number else KeyboardType.Text),
                        modifier = entry.fillMaxWidth().padding(end = 8.dp),
                    )
                }
            }
        }
    }
}

/** A button showing the current choice, which opens a menu of the others. */
@Composable
fun <T> Choice(current: String, options: List<T>, label: (T) -> String, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) {
            Text(current)
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (option in options) {
                DropdownMenuItem(text = { Text(label(option)) }, onClick = { open = false; onPick(option) })
            }
        }
    }
}
