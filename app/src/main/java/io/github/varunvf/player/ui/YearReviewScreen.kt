@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.varunvf.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.data.Heard
import io.github.varunvf.player.data.YearReview
import java.time.LocalDate
import java.time.Month
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle

private const val TOP = 5

/** One year of listening on a page. */
@Composable
fun YearReviewScreen(vm: MainViewModel, onBack: () -> Unit, onOpenPlayer: () -> Unit) {
    val thisYear = remember { LocalDate.now().year }
    val firstYear by vm.firstListenYear.collectAsStateWithLifecycle(null)
    var year by rememberSaveable { mutableIntStateOf(thisYear) }
    val loaded by remember(year) { vm.yearReview(year) }.collectAsStateWithLifecycle(null)

    Scaffold(
        topBar = { TopAppBar(title = { Text("Your year in music") }, navigationIcon = { BackButton(onBack) }) },
        bottomBar = { MiniPlayer(vm, onOpenPlayer) },
        snackbarHost = { MessageHost(vm) },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState())) {
            val years = (thisYear downTo minOf(firstYear ?: thisYear, thisYear)).toList()
            if (years.size > 1) {
                FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (y in years) FilterChip(selected = y == year, onClick = { year = y }, label = { Text("$y") })
                }
            }
            val result = loaded ?: return@Column
            val review = result.getOrNull()
            if (review == null) {
                Text(
                    "Nothing in $year yet. This fills in as you listen, and it stays on this phone.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            } else {
                Review(vm, review)
            }
        }
    }
}

@Composable
private fun Review(vm: MainViewModel, review: YearReview) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column {
            Text("In ${review.year} you listened for", color = quiet)
            Text(formatListening(review.totals.heardMs), style = MaterialTheme.typography.displayMedium, color = MaterialTheme.colorScheme.primary)
            Text("${songCount(review.totals.songs.size)} by ${artistCount(review.totals.artists.size)}, on ${dayCount(review.days)}", color = quiet)
        }
        Months(review)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val date = review.busiestDay.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
            Fact("Biggest day", date, formatListening(review.busiestDayMs), Modifier.weight(1f))
            Fact("Longest run", dayCount(review.longestStreak), "in a row with music", Modifier.weight(1f))
        }
    }
    val songs = review.totals.songs.take(TOP)
    Ranked("Top songs", songs, { it.title }) { song ->
        vm.player.playTracks(songs.map { it.what }, songs.indexOfFirst { it.what == song }, "Top songs of ${review.year}")
    }
    Ranked("Top artists", review.totals.artists.take(TOP), { it })
    Ranked("Top albums", review.totals.albums.take(TOP), { it })
}

@Composable
private fun Months(review: YearReview) {
    val locale = LocalConfiguration.current.locales[0]
    val most = review.monthsMs.max().coerceAtLeast(1)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        review.monthsMs.forEachIndexed { i, ms ->
            val month = Month.of(i + 1)
            val name = month.getDisplayName(TextStyle.FULL_STANDALONE, locale)
            Column(
                Modifier.weight(1f).clearAndSetSemantics { contentDescription = "$name: ${if (ms == 0L) "nothing" else formatListening(ms)}" },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.height(96.dp).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                    Box(
                        Modifier.fillMaxWidth(0.7f).fillMaxHeight((ms.toFloat() / most).coerceAtLeast(0.02f)).background(
                            if (ms == most) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                            RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp),
                        ),
                    )
                }
                Text(
                    month.getDisplayName(TextStyle.NARROW_STANDALONE, locale),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun Fact(label: String, value: String, detail: String, modifier: Modifier) {
    Card(modifier) {
        Column(Modifier.padding(16.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun <T> Ranked(title: String, rows: List<Heard<T>>, name: (T) -> String, onClick: ((T) -> Unit)? = null) {
    if (rows.isEmpty()) return
    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp))
    rows.forEachIndexed { i, row ->
        val place = @Composable { Text("${i + 1}", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary) }
        val time = @Composable { Text(formatListening(row.heardMs)) }
        val label = @Composable { Text(name(row.what), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        if (onClick != null) {
            ListItem(onClick = { onClick(row.what) }, leadingContent = place, supportingContent = time) { label() }
        } else {
            ListItem(leadingContent = place, supportingContent = time) { label() }
        }
    }
}

private fun artistCount(n: Int) = if (n == 1) "1 artist" else "$n artists"

private fun dayCount(n: Int) = if (n == 1) "1 day" else "$n days"
