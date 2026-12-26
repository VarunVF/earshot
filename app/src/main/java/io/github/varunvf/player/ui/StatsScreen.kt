@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.varunvf.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.data.Heard
import io.github.varunvf.player.data.ListeningStats
import io.github.varunvf.player.data.Track
import kotlinx.coroutines.flow.map

private enum class Period(val label: String, val days: Int?) {
    Week("7 days", 7),
    Month("30 days", 30),
    Year("A year", 365),
    All("All time", null),
}

private const val DAY_MS = 24 * 60 * 60 * 1000L
private const val TOP = 10

@Composable
fun StatsScreen(vm: MainViewModel, onBack: () -> Unit, onOpenPlayer: () -> Unit, onOpenYear: () -> Unit) {
    var period by rememberSaveable { mutableStateOf(Period.Month) }
    var clearing by rememberSaveable { mutableStateOf(false) }
    val since = remember(period) { period.days?.let { System.currentTimeMillis() - it * DAY_MS } ?: 0L }
    val loaded by remember(since) { vm.heardSince(since).map(ListeningStats::of) }.collectAsStateWithLifecycle(null)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Listening stats") },
                navigationIcon = { BackButton(onBack) },
                actions = { OverflowMenu(listOf("Clear stats" to { clearing = true })) },
            )
        },
        bottomBar = { MiniPlayer(vm, onOpenPlayer) },
        snackbarHost = { MessageHost(vm) },
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize()) {
            item(key = "period") {
                ChipRow(Period.entries, period, Period::label, { period = it })
            }
            item(key = "year") {
                ListItem(
                    onClick = onOpenYear,
                    supportingContent = { Text("Your top songs, busiest day and more") },
                    leadingContent = { IconTile(EarshotIcons.Star) },
                ) { Text("Your year in music", style = MaterialTheme.typography.titleMedium) }
            }
            val stats = loaded ?: return@LazyColumn
            if (stats.songs.isEmpty()) {
                item(key = "empty") {
                    Text(
                        "Nothing yet. Earshot counts what you listen to from version 0.5.0 on, and never sends it anywhere.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
                return@LazyColumn
            }
            item(key = "total") {
                Column(Modifier.padding(16.dp)) {
                    Text(formatListening(stats.heardMs), style = MaterialTheme.typography.displaySmall)
                    Text(
                        "${songCount(stats.songs.size)}, played ${times(stats.plays)}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            val top = stats.songs.take(TOP)
            ranking("Songs", top, { it.title }, { it.artist }, onClick = { song ->
                vm.player.playTracks(top.map { it.what }, top.indexOfFirst { it.what == song }, "Most played")
            }, cover = true)
            ranking("Artists", stats.artists.take(TOP), { it }, { null })
            ranking("Albums", stats.albums.take(TOP), { it }, { null })
        }
    }

    if (clearing) {
        ConfirmDialog(
            title = "Clear listening stats?",
            text = "This can't be undone. Play counts and favourites stay.",
            confirm = "Clear",
            onConfirm = vm::clearStats,
            onDismiss = { clearing = false },
        )
    }
}

private fun <T> LazyListScope.ranking(
    title: String,
    rows: List<Heard<T>>,
    name: (T) -> String,
    detail: (T) -> String?,
    onClick: ((T) -> Unit)? = null,
    cover: Boolean = false,
) {
    if (rows.isEmpty()) return
    val most = rows.first().heardMs.coerceAtLeast(1)
    item(key = title) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
        )
    }
    items(rows, key = { row -> title + ((row.what as? Track)?.id ?: row.what) }) { row ->
        val about = @Composable {
            Column {
                Text(
                    listOfNotNull(detail(row.what), formatListening(row.heardMs), "played ${times(row.plays)}".takeIf { row.plays > 0 })
                        .joinToString(" · "),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Box(
                    Modifier.padding(top = 6.dp).fillMaxWidth((row.heardMs.toFloat() / most).coerceIn(0.01f, 1f)).height(4.dp)
                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)),
                )
            }
        }
        val picture = if (cover) (@Composable { CoverArt(row.what as? Track, size = 52.dp) }) else null
        val label = @Composable { Text(name(row.what), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        if (onClick != null) {
            ListItem(onClick = { onClick(row.what) }, supportingContent = about, leadingContent = picture) { label() }
        } else {
            ListItem(headlineContent = label, supportingContent = about, leadingContent = picture)
        }
    }
}

private fun times(n: Int) = when (n) {
    1 -> "once"
    2 -> "twice"
    else -> "$n times"
}

/** "3 hr 20 min", or "under a minute". */
fun formatListening(ms: Long): String {
    val minutes = ms / 60_000
    return when {
        minutes < 1 -> "Under a minute"
        minutes < 60 -> "$minutes min"
        minutes % 60 == 0L -> "${minutes / 60} hr"
        else -> "${minutes / 60} hr ${minutes % 60} min"
    }
}
