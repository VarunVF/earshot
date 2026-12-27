@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.varunvf.player.ui

import android.animation.ValueAnimator
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.varunvf.player.data.SortOrder
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.data.formatDuration
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

@Composable
fun BackButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(EarshotIcons.Back, contentDescription = "Back")
    }
}

/**
 * A scroll position that goes back to the top when the order or filter changes. Otherwise a
 * list follows the row that was at the top, wherever the new order puts it.
 */
@Composable
fun rememberTopListState(vararg resetOn: Any?): LazyListState = key(resetOn.asList()) { rememberLazyListState() }

/** Shows the app's short messages, such as "Added 3 songs", on whichever screen is open. */
@Composable
fun MessageHost(vm: MainViewModel) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm.message) {
        vm.message?.let {
            val undo = vm.undoFor(it)
            val result = snackbar.showSnackbar(
                it,
                actionLabel = undo?.label,
                duration = if (undo != null) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            vm.message = null
            // Looked up again, as something later can have said the same while this was showing.
            if (result == SnackbarResult.ActionPerformed) vm.undoFor(it)?.action?.invoke()
        }
    }
    SnackbarHost(snackbar)
}

/** The top of a main screen. [query] is what's being searched for, or null when nothing is. */
@Composable
fun MainTopBar(
    title: String,
    query: String?,
    onQuery: (String?) -> Unit,
    searchHint: String,
    actions: @Composable () -> Unit = {},
) {
    TopAppBar(
        title = {
            if (query == null) {
                Text(title, style = MaterialTheme.typography.headlineMedium)
            } else {
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { focus.requestFocus() }
                TextField(
                    value = query,
                    onValueChange = onQuery,
                    placeholder = { Text(searchHint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge,
                    shape = RoundedCornerShape(18.dp),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
            }
        },
        actions = {
            IconButton(onClick = { onQuery(if (query == null) "" else null) }) {
                Icon(
                    if (query == null) EarshotIcons.Search else EarshotIcons.Close,
                    contentDescription = if (query == null) "Search" else "Close search",
                )
            }
            actions()
        },
    )
}

/** A three-dot menu. [items] pairs each label with what it does. */
@Composable
fun OverflowMenu(
    items: List<Pair<String, () -> Unit>>,
    description: String = "More options",
    icon: ImageVector = EarshotIcons.More,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(icon, contentDescription = description) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for ((label, action) in items) {
                DropdownMenuItem(text = { Text(label) }, onClick = { open = false; action() })
            }
        }
    }
}

@Composable
fun TrackRow(
    track: Track,
    isCurrent: Boolean,
    onClick: () -> Unit,
    onFavourite: () -> Unit,
    menu: List<Pair<String, () -> Unit>>,
    modifier: Modifier = Modifier,
    showArtist: Boolean = true,
    dragHandle: (@Composable () -> Unit)? = null,
    note: String? = null,
    /** What to say under the title in place of the artist and length. */
    about: String? = null,
    /** Lets a long press start ticking songs. While any are ticked, a tap ticks another. */
    selection: Selection? = null,
) {
    val picking = selection?.isOn == true
    val picked = selection != null && track.id in selection.ids
    ListItem(
        onClick = if (picking) ({ selection.toggle(track) }) else onClick,
        onLongClick = selection?.let { { it.toggle(track) } },
        onLongClickLabel = "Select".takeIf { selection != null },
        modifier = modifier.semantics { if (picking) selected = picked },
        colors = if (picked) ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer) else ListItemDefaults.colors(),
        supportingContent = {
            Column {
                Text(
                    about ?: listOfNotNull(
                        "File not found".takeIf { track.isMissing },
                        "No song".takeIf { track.isScoreOnly },
                        track.artist.takeIf { showArtist },
                        formatDuration(track.durationMs),
                    ).joinToString(" · "),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (note != null) {
                    Text(note, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.secondary)
                }
            }
        },
        leadingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!picking) dragHandle?.invoke()
                if (picked) {
                    Box(
                        Modifier.size(52.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center,
                    ) { Icon(EarshotIcons.Tick, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary) }
                } else {
                    CoverArt(track, size = 52.dp)
                }
            }
        },
        trailingContent = {
            if (!picking) {
                Row {
                    FavouriteButton(track, onFavourite)
                    OverflowMenu(menu, description = "Options for ${track.title}")
                }
            }
        },
    ) {
        Text(
            track.title,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** What every list offers for a song, with anything else a list adds. */
fun songMenu(vm: MainViewModel, track: Track, vararg extra: Pair<String, () -> Unit>): List<Pair<String, () -> Unit>> =
    listOfNotNull<Pair<String, () -> Unit>>(
        "Play next" to { vm.enqueue(listOf(track), next = true) },
        "Add to queue" to { vm.enqueue(listOf(track), next = false) },
        "Add to playlist" to { vm.addingToPlaylist = listOf(track) },
        "Practice" to { vm.player.prepareSong(track); vm.openingPractice = true },
        "Score" to { vm.openScore(track) },
        if (track.isScoreOnly) "Add its recording" to { vm.openingRecordings = track.id } else null,
        "Chords" to { vm.player.prepareSong(track); vm.openingChords = track.id },
    ) + extra + listOf(
        "Change cover" to { vm.changingCover = track },
        "Song info" to { vm.openingInfo = track.id },
        "Remove from library" to { vm.removeFromLibrary(listOf(track)) },
    )

/** What to do with a whole list of songs called [name], besides playing it now. */
fun queueMenu(vm: MainViewModel, tracks: List<Track>, name: String): List<Pair<String, () -> Unit>> = listOf(
    "Play in a new queue" to { vm.player.playTracks(tracks, 0, name, asNew = true) },
    "Add all to queue" to { vm.enqueue(tracks, next = false) },
)

fun listMenu(vm: MainViewModel, tracks: List<Track>, name: String): List<Pair<String, () -> Unit>> =
    queueMenu(vm, tracks, name) + ("Add all to playlist" to { vm.addingToPlaylist = tracks })

@Composable
fun FavouriteButton(track: Track, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(
            if (track.favourite) EarshotIcons.HeartFilled else EarshotIcons.Heart,
            contentDescription = if (track.favourite) "Remove from favourites" else "Add to favourites",
            tint = if (track.favourite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** How many there are on the left, how they're sorted on the right. */
@Composable
fun <S : Enum<S>> SortBar(
    summary: String,
    order: SortOrder<S>,
    options: List<S>,
    label: (S) -> String,
    startsDescending: (S) -> Boolean,
    onSort: (SortOrder<S>) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            summary,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Box {
            TextButton(
                onClick = { open = true },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
            ) {
                Text("Sort: ${label(order.by)}", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.width(4.dp))
                DirectionIcon(order.descending)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                for (option in options) {
                    val selected = option == order.by
                    DropdownMenuItem(
                        text = { Text(label(option)) },
                        trailingIcon = { if (selected) DirectionIcon(order.descending) },
                        onClick = {
                            open = false
                            // Choosing the current order again turns it round.
                            onSort(
                                if (selected) order.copy(descending = !order.descending)
                                else SortOrder(option, startsDescending(option)),
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun DirectionIcon(descending: Boolean) {
    Icon(
        if (descending) Icons.Filled.ArrowDownward else Icons.Filled.ArrowUpward,
        contentDescription = if (descending) "Descending" else "Ascending",
        modifier = Modifier.size(18.dp),
    )
}

@Composable
fun PlayButtons(vm: MainViewModel, tracks: List<Track>, name: String, modifier: Modifier = Modifier) {
    val perRow = if (LocalDensity.current.fontScale > 1.3f) 1 else 2 // Big text needs the whole width.
    FlowRow(modifier, Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp), maxItemsInEachRow = perRow) {
        MainButton("Play", { vm.player.playTracks(tracks, 0, name) }, Modifier.weight(1f), EarshotIcons.Play, tracks.isNotEmpty())
        QuietButton("Shuffle", { vm.player.shuffleTracks(tracks, name) }, Modifier.weight(1f), EarshotIcons.Shuffle, tracks.isNotEmpty())
    }
}

/** The one thing a screen most wants the user to do. */
@Composable
fun MainButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true) =
    BlockButton(text, onClick, modifier, icon, enabled, ButtonDefaults.buttonColors())

/** Another choice beside a [MainButton]. */
@Composable
fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true) =
    BlockButton(
        text, onClick, modifier, icon, enabled,
        ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
    )

@Composable
private fun BlockButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier,
    icon: ImageVector?,
    enabled: Boolean,
    colours: ButtonColors,
) {
    Button(onClick, modifier.heightIn(min = 52.dp), enabled, RoundedCornerShape(18.dp), colours) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
        }
        Text(text, style = MaterialTheme.typography.titleSmall)
    }
}

/** A row of choices where one is always picked. It scrolls sideways if they don't all fit. */
@Composable
fun <T> ChipRow(options: List<T>, selected: T, label: (T) -> String, onPick: (T) -> Unit, modifier: Modifier = Modifier, edge: Dp = 16.dp) {
    Row(
        modifier.fillMaxWidth().selectableGroup().horizontalScroll(rememberScrollState()).padding(horizontal = edge),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (option in options) {
            val on = option == selected
            Box(
                Modifier
                    .minimumInteractiveComponentSize()
                    .clip(CircleShape)
                    .background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer)
                    .selectable(on, role = Role.Tab) { onPick(option) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Text(
                    label(option),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** A quiet heading over part of a screen. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 6.dp).semantics { heading() },
    )
}

/** An icon on a rounded square, where a list has no cover to show. */
@Composable
fun IconTile(icon: ImageVector, tint: Color = MaterialTheme.colorScheme.secondary, size: Dp = 52.dp) {
    Box(
        Modifier.size(size).background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(14.dp)),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, tint = tint) }
}

@Composable
fun EarshotSwitch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)? = null) {
    Switch(checked, onCheckedChange, colors = SwitchDefaults.colors(checkedThumbColor = Color.White))
}

/** Colours for a list row with a switch. The switch says it's on, so the row needn't light up too. */
@Composable
fun plainRow(): ListItemColors = ListItemDefaults.colors(
    selectedContainerColor = Color.Transparent,
    selectedContentColor = MaterialTheme.colorScheme.onSurface,
    selectedLeadingContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    selectedSupportingContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
)

/** The screens that the bar at the bottom switches between. */
enum class MainTab(val label: String, val icon: ImageVector) {
    Library("Library", EarshotIcons.Library),
    Playlists("Playlists", EarshotIcons.Playlists),
    Favourites("Favourites", EarshotIcons.Heart),
    Settings("Settings", EarshotIcons.Settings),
}

/** What's playing, over the bar that switches between the main screens. */
@Composable
fun MainBar(vm: MainViewModel, current: MainTab, onPick: (MainTab) -> Unit, onOpenPlayer: () -> Unit) {
    Column(Modifier.background(MaterialTheme.colorScheme.surface)) {
        MiniPlayer(vm, onOpenPlayer, atBottom = false)
        val backups by vm.autoBackup.collectAsStateWithLifecycle()
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(Modifier.fillMaxWidth().navigationBarsPadding().selectableGroup()) {
            for (tab in MainTab.entries) {
                val on = tab == current
                val colour = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                Column(
                    Modifier.weight(1f).selectable(on, role = Role.Tab) { onPick(tab) }.padding(top = 10.dp, bottom = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    // Backups run out of sight, so a dot leads to what's wrong with them.
                    val problem = tab == MainTab.Settings && backups?.problem != null
                    BadgedBox({ if (problem) Badge(Modifier.semantics { contentDescription = "Backup failed" }) }) {
                        Icon(tab.icon, contentDescription = null, tint = colour)
                    }
                    Text(tab.label, style = MaterialTheme.typography.labelMedium, color = colour, maxLines = 1)
                }
            }
        }
    }
}

/**
 * One line that slowly scrolls past if it's too long, unless the user has turned animations off.
 * It fades out in the [edge] at each side, so the words start and end there rather than being cut.
 */
@Composable
fun ScrollingText(text: String, style: TextStyle, edge: Dp, modifier: Modifier = Modifier) {
    if (!remember { ValueAnimator.areAnimatorsEnabled() }) {
        Text(text, modifier.padding(horizontal = edge), style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
        return
    }
    Text(
        text,
        style = style,
        maxLines = 1,
        softWrap = false,
        modifier = modifier
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val part = edge.toPx() / size.width
                val fade = Brush.horizontalGradient(0f to Color.Transparent, part to Color.Black, 1 - part to Color.Black, 1f to Color.Transparent)
                drawRect(fade, blendMode = BlendMode.DstIn)
            }
            .basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 2_500, initialDelayMillis = 2_000, velocity = 28.dp)
            .padding(horizontal = edge),
    )
}

/**
 * Shows what's playing near the bottom of a screen, once something is. The home screen widget
 * (widget_player.xml) looks the same, so change them together.
 */
@Composable
fun MiniPlayer(vm: MainViewModel, onOpenPlayer: () -> Unit, atBottom: Boolean = true) {
    val state by vm.player.state.collectAsStateWithLifecycle()
    val track by vm.currentTrack.collectAsStateWithLifecycle()
    if (state.mediaId == null) return
    val lifecycle = shownLifecycle()
    val played by produceState(0f, state.mediaId, state.isPlaying, state.durationMs) {
        while (true) {
            lifecycle.awaitShown()
            value = if (state.durationMs > 0) (vm.player.position().toFloat() / state.durationMs).coerceIn(0f, 1f) else 0f
            delay(500)
        }
    }
    val line = MaterialTheme.colorScheme.primary
    val rest = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)
    val head = if (isLight()) line else Color.White
    var held by remember(state.mediaId) { mutableStateOf(false) }
    var dragged by remember(state.mediaId) { mutableStateOf<Float?>(null) }
    LaunchedEffect(state.mediaId, held, dragged) {
        // Stays where it was let go until the position above has caught up, or it would jump back for a moment.
        if (!held) {
            delay(600)
            dragged = null
        }
    }
    val at = dragged ?: played
    val duration = state.durationMs
    val scrubReach = with(LocalDensity.current) { SCRUB_REACH.toPx() }
    val goTo = { to: Float -> vm.player.seekTo((to * duration).toLong()) }
    Surface(
        onClick = onOpenPlayer,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        // Sets it apart from the list behind it, which is nearly the same colour.
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)),
        modifier = Modifier
            .then(if (atBottom) Modifier.navigationBarsPadding() else Modifier)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Box {
            Row(
                Modifier
                    .fillMaxWidth()
                    // Near the sides, a drag would otherwise be the phone's own gesture for going back.
                    .systemGestureExclusion { Rect(0f, it.size.height - scrubReach, it.size.width.toFloat(), it.size.height.toFloat()) }
                    .scrubs(
                        state.mediaId to duration,
                        enabled = duration > 0,
                        onDrag = { held = true; dragged = it },
                        onLetGo = { to -> to?.let(goTo) ?: run { dragged = null }; held = false },
                    )
                    .drawBehind {
                        // Starts and ends clear of the rounded corners, so none of it is cut off.
                        val thick = 3.dp.toPx()
                        val from = Offset(LINE_INSET.toPx(), size.height - 9.dp.toPx() - thick / 2)
                        val full = size.width - 2 * from.x
                        val round = CornerRadius(thick / 2)
                        drawRoundRect(rest, from, Size(full, thick), round)
                        if (at > 0f) drawRoundRect(line, from, Size((full * at).coerceAtLeast(thick), thick), round)
                        if (duration > 0) drawCircle(head, (if (held) 8.dp else 6.dp).toPx(), Offset(from.x + full * at, from.y + thick / 2))
                    }
                    .padding(start = 10.dp, end = 4.dp, top = 10.dp, bottom = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CoverArt(track ?: state.outside, size = 44.dp, corner = 10.dp)
                Spacer(Modifier.width(4.dp))
                Column(Modifier.weight(1f)) {
                    ScrollingText(state.title.orEmpty(), MaterialTheme.typography.titleSmall, edge = 8.dp)
                    val under = if (held) "${formatPosition((at * duration).toLong())} / ${formatDuration(duration)}" else state.artist
                    under?.let {
                        Text(
                            it,
                            Modifier.padding(horizontal = 8.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                IconButton(onClick = vm.player::previous) { Icon(EarshotIcons.Previous, contentDescription = "Previous song") }
                IconButton(onClick = vm.player::togglePlay) {
                    Icon(
                        if (state.isPlaying) EarshotIcons.Pause else EarshotIcons.Play,
                        contentDescription = if (state.isPlaying) "Pause" else "Play",
                    )
                }
                IconButton(onClick = vm.player::next) { Icon(EarshotIcons.Next, contentDescription = "Next song") }
            }
            // For screen readers, which can't drag the line above.
            if (duration > 0) {
                Box(Modifier.matchParentSize(), contentAlignment = Alignment.BottomCenter) {
                    Box(
                        Modifier.fillMaxWidth().height(18.dp).semantics(mergeDescendants = true) {
                            contentDescription = "Move through the song"
                            // In steps of 5%, as changes can be read aloud and this would change all the time.
                            progressBarRangeInfo = ProgressBarRangeInfo((at * 20).roundToInt() / 20f, 0f..1f)
                            setProgress {
                                val to = it.coerceIn(0f, 1f)
                                dragged = to // So that the next step starts from here.
                                goTo(to)
                                true
                            }
                        },
                    )
                }
            }
        }
    }
}

/** From the sides of the mini-player to its line. */
private val LINE_INSET = 16.dp

/** How far up from the bottom of the mini-player a drag moves through the song. */
private val SCRUB_REACH = 32.dp

/**
 * Follows a sideways drag that starts near the bottom edge, as a part of the line there. Taps are left to the buttons
 * and the mini-player itself. [onLetGo] gets null if the drag was cut short, so it shouldn't count.
 */
private fun Modifier.scrubs(key: Any?, enabled: Boolean, onDrag: (Float) -> Unit, onLetGo: (Float?) -> Unit) = if (!enabled) this else pointerInput(key) {
    val inset = LINE_INSET.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (down.position.y < size.height - SCRUB_REACH.toPx()) return@awaitEachGesture
        fun part(x: Float) = ((x - inset) / (size.width - 2 * inset)).coerceIn(0f, 1f)
        val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ ->
            // A swipe up or down that strays sideways isn't meant for the line.
            val moved = change.position - down.position
            if (abs(moved.x) > abs(moved.y)) change.consume()
        } ?: return@awaitEachGesture
        var to = part(start.position.x)
        var done = false
        try {
            onDrag(to)
            done = horizontalDrag(start.id) {
                to = part(it.position.x)
                onDrag(to)
                it.consume()
            }
        } finally {
            onLetGo(if (done) to else null)
        }
    }
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = { onDismiss(); onConfirm() }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
