package io.github.varunvf.player.ui

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.varunvf.player.data.Practice
import io.github.varunvf.player.data.SavedScore
import io.github.varunvf.player.data.Section
import io.github.varunvf.player.data.SongTuning
import io.github.varunvf.player.data.Track
import io.github.varunvf.player.data.details
import io.github.varunvf.player.playback.SongClock
import io.github.varunvf.player.score.CursorAt
import io.github.varunvf.player.score.Notation
import io.github.varunvf.player.score.Part
import io.github.varunvf.player.score.ScoreShelf.Companion.arePictures
import io.github.varunvf.player.score.ScoreTiming
import io.github.varunvf.player.score.SheetColours
import io.github.varunvf.player.score.SheetLabel
import io.github.varunvf.player.score.SheetLayout
import io.github.varunvf.player.score.TabTuning
import io.github.varunvf.player.score.TextTab
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** A tab or score that follows a song. Practice mode is on meanwhile, set up as the song was last left. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScoreScreen(
    vm: MainViewModel,
    trackId: Long,
    onBack: () -> Unit,
    scores: ScoreViewModel = viewModel(),
    onAddRecording: (Track) -> Unit = {},
    onOpenTuner: (Track) -> Unit = {},
) {
    val practised = rememberPractisedSong(vm, trackId, onBack, onLeave = { scores.setTapped(); scores.hear(null) })
    val back = practised.leave
    val song = practised.song
    if (song == null) return
    LaunchedEffect(song.id) { scores.open(song) }

    // File managers don't know these types, so allow any and check the contents.
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) scores.add(uris, inOrder = false) }
    val choose = { pick.launch(arrayOf("*/*")) }
    val picker = rememberPicturePicker { scores.add(it, inOrder = true) }
    var typing by rememberSaveable { mutableStateOf(false) }
    if (typing) {
        TabDialog(
            before = scores.text,
            onDone = { text, _ ->
                typing = false
                scores.add(text)
            },
            onDismiss = { typing = false },
        )
    }
    var naming by rememberSaveable { mutableStateOf(false) }
    if (naming) {
        NameDialog(
            "Change its name",
            confirm = "Save",
            taken = emptyList(),
            onConfirm = { vm.saveDetails(song.id, song.details.copy(title = it)) },
            onDismiss = { naming = false },
            initial = song.title,
        )
    }
    var liningUp by rememberSaveable { mutableStateOf(false) }
    var arranging by rememberSaveable { mutableStateOf(false) }
    var settingClicks by rememberSaveable { mutableStateOf(false) }
    val setClicks = {
        scores.setTapped() // The dialog begins with it.
        settingClicks = true
    }
    LaunchedEffect(vm.settingClicksOf) {
        if (vm.settingClicksOf == song.id) settingClicks = true
        vm.settingClicksOf = null
    }
    LaunchedEffect(scores.asksForClicks) {
        if (scores.asksForClicks) settingClicks = true
        scores.asksForClicks = false
    }
    // While pages are being added, how many there will be isn't known.
    val opening = scores.clicks.takeUnless { scores.adding }
    if (settingClicks && opening != null) {
        ClicksDialog(opening, arePictures = scores.pages?.arePictures == true, onSet = scores::changeClicks) { settingClicks = false }
    }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(scores.message) {
        scores.message?.let { snackbar.showSnackbar(it) }
        scores.message = null
    }

    DisposableEffect(scores) { onDispose { scores.forgetDrawnPages() } }

    val sheet = scores.sheet
    val opened = scores.pages
    val pages = if (opened == null) null else rememberPagePlace(vm, scores, opened, song, settingTurns = liningUp)
    if (arranging && opened?.arePictures == true) PicturesDialog(scores, pages!!) { arranging = false }
    val wide = LocalConfiguration.current.screenWidthDp >= WIDE_DP
    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(song.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = back) { Icon(EarshotIcons.Back, contentDescription = "Back") } },
                actions = {
                    if (pages != null && wide) PageButtons(pages, settingTurns = liningUp) { liningUp = true }
                    TunerButton(vm, song, onOpenTuner)
                    if (song.isScoreOnly) {
                        OverflowMenu(
                            listOfNotNull(
                                if (opening != null) "Metronome" to setClicks else null,
                                if (opened?.arePictures == true) "Pictures" to { arranging = true } else null,
                                if (sheet != null || pages != null) "Add its recording" to { onAddRecording(song) } else null,
                                "Change its name" to { naming = true },
                                "Add to playlist" to { vm.addingToPlaylist = listOf(song) },
                                if (scores.text != null) "Edit this tab" to { typing = true } else null,
                                scores.tuning?.takeIf { it.differs && it.prefersSong }?.written?.let { "Use the tab's ${it.name}" to { scores.preferSongTuning(false) } },
                                "Use another file" to choose,
                                // Practice mode ends with it, which closes this screen.
                                "Remove this score" to { vm.removeFromLibrary(listOf(song)) },
                            ),
                        )
                    } else if (sheet != null || pages != null) {
                        OverflowMenu(
                            listOfNotNull(
                                if (sheet != null) "Line up with the song" to { liningUp = true } else null,
                                if (pages != null && pages.count > 1) "Page turns" to { liningUp = true } else null,
                                if (opened?.arePictures == true) "Pictures" to { arranging = true } else "Use pictures" to { picker.pick() },
                                (if (scores.text == null) "Paste a tab" else "Edit this tab") to { typing = true },
                                scores.tuning?.takeIf { it.differs && it.prefersSong }?.written?.let { "Use the tab's ${it.name}" to { scores.preferSongTuning(false) } },
                                "Use another file" to choose,
                                "Remove this score" to { liningUp = false; scores.remove() },
                            ),
                        )
                    }
                },
            )
        },
        snackbarHost = {
            // Both can have something to say, such as when a score was lined up but that couldn't be saved.
            Column {
                MessageHost(vm)
                SnackbarHost(snackbar)
            }
        },
        bottomBar = {
            val timing = scores.timing
            if (sheet != null && timing != null) {
                PractiseControls(vm, { if (liningUp) LiningUp(vm, scores, timing) { liningUp = false } }, moves = true) { LoopedBars(vm, timing, it) }
            } else if (pages != null) {
                val clicks = scores.clicks
                val above = @Composable {
                    if (clicks != null) {
                        if (!scores.adding) ClickTools(vm, scores, clicks, pages.pages.arePictures) { setClicks() }
                    } else if (liningUp) SetTurns(vm, scores, pages, wide) { liningUp = false }
                }
                PractiseControls(vm, above, moves = true, bpm = clicks?.bpm) { LoopedPage(vm, scores.turns, song, it, pages.pages.arePictures) }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            when {
                !scores.opened || scores.adding -> LinearProgressIndicator(Modifier.fillMaxWidth())
                pages != null -> {
                    if (!wide) PageButtons(pages, settingTurns = liningUp, Modifier.fillMaxWidth()) { liningUp = true }
                    Box {
                        PageView(vm, scores, pages, settingTurns = liningUp)
                        // Over the pages, as most take only a moment and the pages would jump.
                        if (scores.makingWhole != null) Column(Modifier.background(MaterialTheme.colorScheme.surface)) { SoundProgress(scores) }
                    }
                }
                sheet == null && song.isScoreOnly -> LostScore(scores.missing, choose) { picker.pick() }
                sheet == null -> NoScore(scores.missing, choose, { picker.pick() }) { typing = true }
                else -> {
                    if (scores.skipped.isNotEmpty()) SkippedRow(scores.skipped, onFix = { typing = true }) { scores.skipped = emptyList() }
                    scores.tuning?.let { TuningRow(vm, scores, song, it) }
                    Choices(scores)
                    SoundProgress(scores)
                    if (scores.making == null && scores.makingWhole == null && scores.listening) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Page(vm, scores, song)
                }
            }
        }
    }
}

/** How much of the score's sound has been made, while that's going on. */
@Composable
private fun SoundProgress(scores: ScoreViewModel) {
    if (scores.makingWhole != null) {
        Text(
            "Getting its sound ready",
            Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    val made = scores.making ?: scores.makingWhole ?: return
    LinearProgressIndicator({ made }, Modifier.fillMaxWidth())
}

/** Android's own backup brings a score back without its file. */
@Composable
private fun LostScore(missing: SavedScore?, onChoose: () -> Unit, onPictures: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("This score's file isn't on this phone", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(
            "Choose it again, or restore a backup that you saved with Earshot. Your notes and loops are still here.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (missing?.arePictures == true) MainButton("Choose pictures", onPictures) else MainButton("Choose a file", onChoose)
    }
}

@Composable
private fun NoScore(missing: SavedScore?, onChoose: () -> Unit, onPictures: () -> Unit, onPaste: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            when {
                missing == null -> "Follow a tab or score as the song plays"
                missing.arePictures -> "This song's pictures aren't on this phone"
                else -> "This song's PDF isn't on this phone"
            },
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            when {
                missing == null -> "Use a Guitar Pro or MusicXML file, a guitar or bass tab written as text, a PDF, or pictures such as screenshots of a tab. For PDFs and pictures, you say when each page starts."
                missing.arePictures -> "Backups leave out big ones. Choose them again, and they'll turn as you set them."
                else -> "Backups leave out big PDFs. Choose it again, and its pages will turn as you set them."
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        MainButton("Choose a file", onChoose)
        QuietButton("Choose pictures", onPictures)
        QuietButton("Paste a tab", onPaste)
    }
}

/** Says that part of a tab is missing, once it's been added. */
@Composable
private fun SkippedRow(skipped: List<TextTab.Skipped>, onFix: () -> Unit, onHide: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        SkippedLines(skipped, Modifier.weight(1f))
        TextButton(onClick = onFix) { Text("Fix") }
        IconButton(onClick = onHide) { Icon(EarshotIcons.Close, contentDescription = "Hide") }
    }
}

/** Says when a text tab is written for a different tuning from the song's, as the tuner does. */
@Composable
private fun TuningRow(vm: MainViewModel, scores: ScoreViewModel, song: Track, tuning: TabTuning) {
    val songs = tuning.songs
    val written = tuning.written
    if (!tuning.differs || tuning.prefersSong || songs == null || written == null) return
    val colours = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .background(colours.surfaceContainer, RoundedCornerShape(16.dp))
            .padding(start = 16.dp, end = 16.dp, top = 10.dp),
    ) {
        Text("Song uses ${songs.name}. This tab is in ${written.name}.", style = MaterialTheme.typography.bodyMedium, color = colours.secondary)
        FlowRow {
            TextButton(onClick = { scores.preferSongTuning(true) }, contentPadding = PaddingValues(end = 16.dp)) { Text("Use ${songs.name}") }
            TextButton(onClick = { vm.setSongTuning(SongTuning(song.id, written.toString(), tuning.capo)) }, contentPadding = PaddingValues(end = 16.dp)) { Text("Save ${written.name}") }
        }
    }
}

@Composable
private fun SkippedLines(skipped: List<TextTab.Skipped>, modifier: Modifier = Modifier) {
    val more = skipped.size - MOST_SKIPPED_SHOWN
    val shown = skipped.take(MOST_SKIPPED_SHOWN).map { "$it" } + if (more > 0) listOf("And $more more like this") else emptyList()
    Text(shown.joinToString("\n"), modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}

/**
 * For a tab from a website or a message. It starts with what's been copied, if that's a tab. With [named], it has no song, so
 * this asks what to call it.
 */
@Composable
fun TabDialog(before: String?, onDone: (text: String, name: String) -> Unit, onDismiss: () -> Unit, named: Boolean = false) {
    val clipboard = LocalClipboard.current
    var text by rememberSaveable { mutableStateOf(before.orEmpty()) }
    var name by rememberSaveable { mutableStateOf("") }
    var tooLong by rememberSaveable { mutableStateOf(false) }
    // Cutting its end off would lose it without a word. A file can have a longer one, which can still be corrected.
    val change = { new: String ->
        tooLong = new.length > maxOf(MOST_TAB_TEXT, before.orEmpty().length)
        if (!tooLong) text = new
    }
    LaunchedEffect(Unit) {
        if (text.isNotEmpty()) return@LaunchedEffect
        val copied = clipboard.getClipEntry()?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
        if (copied != null && TextTab.isTab(copied)) change(copied)
    }
    val isTab = remember(text) { TextTab.isTab(text) }
    val skipped = remember(text) { TextTab.skipped(text) }
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (before == null) "Paste a tab" else "Edit this tab", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    TextButton(onClick = { onDone(text, name) }, enabled = isTab) { Text(if (before == null) "Add" else "Save") }
                }
                if (named) {
                    BasicTextField(
                        name,
                        { name = it },
                        Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(14.dp))
                            .padding(12.dp)
                            .semantics { contentDescription = "Name" },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        decorationBox = { field ->
                            if (name.isEmpty()) Text("Name, such as the song it's from", color = MaterialTheme.colorScheme.outline)
                            field()
                        },
                    )
                }
                Text(
                    "It needs bar lines, and four beats in each bar unless it says something like 3/4. Notes last as long as the space after them.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (tooLong) {
                    Text("That's too long to put here. Try it as a file.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                } else if (skipped.isNotEmpty()) {
                    SkippedLines(skipped)
                } else if (!isTab && text.isNotBlank()) {
                    Text(
                        "There's no tab here yet. It needs 6 lines of dashes together, one for each string, or 4 for bass.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                BasicTextField(
                    text,
                    change,
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(14.dp))
                        .verticalScroll(rememberScrollState())
                        // The strings only line up if long lines don't wrap.
                        .horizontalScroll(rememberScrollState())
                        .padding(12.dp)
                        .semantics { contentDescription = "Tab" },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    decorationBox = { field ->
                        if (text.isEmpty()) {
                            Text(EXAMPLE, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                        }
                        field()
                    },
                )
            }
        }
    }
}

/** Which instrument, how it's written, and what to hear. */
@Composable
private fun Choices(scores: ScoreViewModel) {
    val sheet = scores.sheet ?: return
    val part = sheet.parts[scores.part]
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Choice(part.name, sheet.parts.map { it.name to { scores.pickPart(it.index) } }, "Instrument")
        if (part.hasTab) {
            Choice(label(scores.notation), Notation.entries.map { label(it) to { scores.pickNotation(it) } }, "Notation")
        }
        // With one instrument and no recording, there's nothing else to hear.
        if (!scores.isAlone || sheet.parts.size > 1) Hear(scores, sheet.parts)
    }
}

/** The recording, or any mix of the score's instruments. Stays open so that several can be picked. */
@Composable
private fun Hear(scores: ScoreViewModel, parts: List<Part>) {
    var open by remember { mutableStateOf(false) }
    val alone = scores.isAlone
    val all = parts.map { it.index }.toSet()
    val heard = scores.hearing ?: if (alone) all else null
    val shown = "Hear: ${hearingLabel(heard, parts)}"
    Box {
        FilterChip(
            selected = scores.hearing != null,
            onClick = { open = true },
            label = { Text(shown, maxLines = 1) },
            trailingIcon = { Icon(EarshotIcons.Down, contentDescription = null) },
        )
        DropdownMenu(open, onDismissRequest = { open = false }) {
            if (!alone) {
                DropdownMenuItem(
                    text = { Text("The recording") },
                    leadingIcon = { RadioButton(heard == null, onClick = null) },
                    onClick = { scores.hear(null); open = false },
                )
                HorizontalDivider()
            }
            if (parts.size > 1) {
                DropdownMenuItem(
                    text = { Text("All instruments") },
                    leadingIcon = { Checkbox(heard == all, onCheckedChange = null) },
                    onClick = { scores.hear(if (heard == all) null else all) },
                )
            }
            for (part in parts) {
                DropdownMenuItem(
                    text = { Text(part.name) },
                    leadingIcon = { Checkbox(heard != null && part.index in heard, onCheckedChange = null) },
                    onClick = { scores.toggleHearing(part.index) },
                )
            }
        }
    }
}

private fun hearingLabel(heard: Set<Int>?, parts: List<Part>): String {
    val names = parts.filter { heard != null && it.index in heard }.map { it.name }
    val left = parts.filter { heard != null && it.index !in heard }
    return when {
        heard == null -> "the recording"
        names.size == 1 -> "just ${names[0]}"
        left.isEmpty() -> "all instruments"
        left.size == 1 -> "all but ${left[0].name}"
        names.size == 2 -> names.joinToString(" and ")
        else -> "${names.size} instruments"
    }
}

private fun label(notation: Notation) = when (notation) {
    Notation.Tab -> "Tab"
    Notation.Both -> "Tab and notes"
    Notation.Notes -> "Notes"
}

@Composable
private fun Choice(shown: String, items: List<Pair<String, () -> Unit>>, description: String, on: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = on,
            onClick = { open = true },
            label = { Text(shown, maxLines = 1) },
            trailingIcon = { Icon(EarshotIcons.Down, contentDescription = null) },
            modifier = Modifier.semantics { contentDescription = "$description: $shown" },
        )
        DropdownMenu(open, onDismissRequest = { open = false }) {
            for ((name, action) in items) DropdownMenuItem(text = { Text(name) }, onClick = { open = false; action() })
        }
    }
}

/** The score itself. It turns its own pages, and tapping a bar goes there. */
@Composable
private fun Page(vm: MainViewModel, scores: ScoreViewModel, song: Track) {
    val sections by remember(song.id) { vm.sectionsFor(song.id) }.collectAsStateWithLifecycle(null)
    val colours = MaterialTheme.colorScheme.run { SheetColours(onSurface.toArgb(), outline.toArgb(), onSurfaceVariant.toArgb()) }
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 4.dp)) {
        val density = LocalDensity.current.density
        val width = constraints.maxWidth
        val labelled = sections?.isNotEmpty() ?: return@BoxWithConstraints
        LaunchedEffect(width, density, colours, labelled) { scores.setPage(width, density, colours, labelled) }
        val layout = scores.layout
        val timing = scores.timing
        if (layout == null || timing == null || layout.width != width) {
            CircularProgressIndicator(Modifier.align(Alignment.Center))
            return@BoxWithConstraints
        }
        val player by vm.player.state.collectAsStateWithLifecycle()
        val practice by vm.practice.state.collectAsStateWithLifecycle()
        val cursor = cursor(vm, layout, timing, player.isPlaying, practice?.speed ?: 100)
        val list = rememberLazyListState()
        /** The bars under the user's finger, as they're played, while they pick what to loop. */
        var picking by remember(layout, timing) { mutableStateOf<IntRange?>(null) }
        TurnPages(list, layout, cursor, held = picking != null)
        val loop = practice?.practice?.let { p ->
            val from = p.loopStartMs
            val to = p.loopEndMs
            if (from == null || to == null) null else timing.barsIn(from, to)
        }
        val looped = (picking ?: loop)?.map { timing.bars[it].bar }?.toSet().orEmpty()
        val on = MaterialTheme.colorScheme.primary
        val mine = MaterialTheme.colorScheme.secondary
        val names = remember(layout, timing, sections) { layout.labels(sections.orEmpty(), timing) }
        val haptics = LocalHapticFeedback.current
        val touch = Modifier.pointerInput(layout, timing) {
            barGestures(
                list,
                layout,
                onTap = { bar -> onBar(vm, timing, bar) },
                onPick = { from, to ->
                    val bars = timing.barsBetween(from, to, vm.exactPosition().toDouble())
                    if (bars != picking) haptics.performHapticFeedback(if (picking == null) HapticFeedbackType.LongPress else HapticFeedbackType.SegmentTick)
                    picking = bars
                },
                onDone = { keep ->
                    picking?.takeIf { keep }?.let { bars ->
                        val range = timing.songRange(bars)
                        vm.practice.change { it.withParts(listOf(range)) }
                        if (vm.exactPosition() !in range) vm.practice.goToLoopStart()
                    }
                    picking = null
                },
            )
        }
        LazyColumn(touch.fillMaxSize().semantics { contentDescription = "Score" }, list) {
            itemsIndexed(layout.pieces, key = { _, piece -> piece.id }) { index, piece ->
                val below = layout.pieces.getOrNull(index + 1)?.y ?: layout.height
                val image by produceState<Bitmap?>(null, layout, piece.id) { value = scores.draw(layout, piece) }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(with(LocalDensity.current) { (below - piece.y).toDp() })
                        .drawBehind {
                            for (bar in looped) {
                                val box = layout.boxes[bar] ?: continue
                                if (box.bottom < piece.y || box.top > below) continue
                                drawRect(mine, Offset(box.left.toFloat(), box.top.toFloat() - piece.y), Size((box.right - box.left).toFloat(), (box.bottom - box.top).toFloat()), alpha = 0.14f)
                            }
                            image?.let { drawImage(it.asImageBitmap(), Offset(piece.x.toFloat(), 0f)) }
                            val at = cursor.value ?: return@drawBehind
                            if (at.bottom < piece.y || at.top > below) return@drawBehind
                            val thick = 3.dp.toPx()
                            drawRoundRect(on, Offset(at.x - thick / 2, at.top - piece.y), Size(thick, at.bottom - at.top), CornerRadius(thick / 2), alpha = 0.85f)
                        },
                ) {
                    for ((i, name) in names.withIndex()) {
                        if (name.top < piece.y || name.top >= below) continue
                        val end = names.getOrNull(i + 1)?.takeIf { it.top == name.top }?.x ?: width.toFloat()
                        SectionName(name, practice?.practice, room = end - name.x, bottom = name.top - piece.y) { section ->
                            vm.practice.change { it.withParts(listOfNotNull(section?.let { s -> s.startMs..s.endMs })) }
                            if (section != null) vm.practice.goToLoopStart()
                        }
                    }
                }
            }
        }
    }
}

/**
 * A section's name above the bar it starts in. Tapping it loops the section, and again stops. Where several start
 * together, each tap goes on to the next one. It ends at [bottom], in pixels, and is no wider than [room].
 */
@Composable
private fun SectionName(label: SheetLabel, practice: Practice?, room: Float, bottom: Float, onLoop: (Section?) -> Unit) {
    val colours = MaterialTheme.colorScheme
    val on = label.sections.indexOfFirst { practice?.loopStartMs == it.startMs && practice.loopEndMs == it.endMs && practice.parts == null }
    val next = label.sections.getOrNull(on + 1)
    val said = next?.let { "Loop ${it.name}" } ?: "Stop looping ${label.sections[on].name}"
    val colour = if (on >= 0) colours.onSecondary else colours.secondary
    Row(
        Modifier
            .layout { measurable, constraints ->
                val placed = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0, maxWidth = (room - 2.dp.toPx()).toInt().coerceAtLeast(0)))
                layout(placed.width, placed.height) { placed.place(label.x.toInt(), (bottom - 2.dp.toPx()).toInt() - placed.height) }
            }
            .clip(RoundedCornerShape(6.dp))
            .background(if (on >= 0) colours.secondary else colours.secondary.copy(alpha = 0.14f))
            .clickable(onClickLabel = said, role = Role.Button) { onLoop(next) }
            .semantics { contentDescription = said }
            .padding(horizontal = 6.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // The score may say the name itself.
        if (label.text.isNotEmpty()) {
            Text(label.text, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelMedium, color = colour, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(EarshotIcons.Repeat, contentDescription = null, Modifier.size(14.dp), tint = colour)
    }
}

/**
 * Tapping a bar, or holding one and dragging to others. [onPick] gets the bar that was held and the one under the finger
 * now, then [onDone] whether to keep them. Near the top or bottom, the score scrolls to reach more.
 */
private suspend fun PointerInputScope.barGestures(
    list: LazyListState,
    layout: SheetLayout,
    onTap: (bar: Int) -> Unit,
    onPick: (from: Int, to: Int) -> Unit,
    onDone: (keep: Boolean) -> Unit,
) {
    /** How far down the whole score a point on the screen is. */
    fun down(y: Float): Float? {
        val shown = list.layoutInfo.visibleItemsInfo
        val item = shown.lastOrNull { it.offset <= y } ?: shown.firstOrNull() ?: return null
        return y - item.offset + layout.pieces[item.index].y
    }
    awaitEachGesture {
        val first = awaitFirstDown()
        val held = awaitLongPressOrCancellation(first.id)
        if (held == null) {
            val last = currentEvent.changes.firstOrNull { it.id == first.id } ?: return@awaitEachGesture
            val still = (last.position - first.position).getDistance() < viewConfiguration.touchSlop
            if (last.changedToUp() && still) down(last.position.y)?.let { layout.barAt(last.position.x, it) }?.let(onTap)
            return@awaitEachGesture
        }
        val from = down(held.position.y)?.let { layout.barAt(held.position.x, it) } ?: return@awaitEachGesture
        onPick(from, from)
        var at = held.position
        var keep = false
        try {
            while (true) {
                // Ahead of the list, which would scroll instead.
                val event = withTimeoutOrNull(FRAME_MS) { awaitPointerEvent(PointerEventPass.Initial) }
                val finger = event?.changes?.firstOrNull { it.id == first.id }
                event?.changes?.forEach { it.consume() }
                if (event != null && finger == null) break
                if (finger != null) at = finger.position
                if (finger?.pressed == false) {
                    keep = true
                    break
                }
                val edge = EDGE.toPx()
                val over = if (at.y < edge) at.y - edge else (at.y - (size.height - edge)).coerceAtLeast(0f)
                if (event == null && over != 0f) list.dispatchRawDelta(over.coerceIn(-edge, edge) / 8)
                down(at.y)?.let { layout.barNear(at.x, it) }?.let { onPick(from, it) }
            }
        } finally {
            onDone(keep)
        }
    }
}

/** Goes to a bar. In a repeat, it's the time through that's nearest to where the song is. */
private fun onBar(vm: MainViewModel, timing: ScoreTiming, bar: Int) {
    val now = vm.exactPosition().toDouble()
    val start = timing.bars.filter { it.bar == bar }.map { timing.songMs(it.startMs) }.minByOrNull { kotlin.math.abs(it - now) } ?: return
    vm.player.seekTo(start.toLong().coerceAtLeast(0))
}

/** The bars in a loop, as they're played. Loops are in whole milliseconds, so their ends can be just past a bar's. */
private fun ScoreTiming.barsIn(startMs: Long, endMs: Long): IntRange = barAt(startMs + LOOSE_MS).let { it..barAt(endMs - LOOSE_MS).coerceAtLeast(it) }

/** Where the line is. Only read it while drawing or in a derived state, as it changes all the time. */
@Composable
private fun cursor(vm: MainViewModel, layout: SheetLayout, timing: ScoreTiming, playing: Boolean, speed: Int): State<CursorAt?> {
    val at = remember(layout) { mutableStateOf(layout.cursor(timing.scoreMs(vm.exactPosition().toDouble()))) }
    val isPlaying by rememberUpdatedState(playing)
    val lifecycle = shownLifecycle()
    LaunchedEffect(layout, timing, speed) {
        while (true) {
            val clock = SongClock()
            var playedAt = SystemClock.uptimeMillis() - if (isPlaying) 0 else CATCH_UP_MS
            // When a loop goes back to its start, the player stops for a moment, but the sound carries on.
            while (isPlaying || vm.isMeantToPlay() && SystemClock.uptimeMillis() - playedAt < CATCH_UP_MS) withFrameMillis {
                val now = SystemClock.uptimeMillis()
                if (isPlaying) playedAt = now
                at.value = layout.cursor(timing.scoreMs(clock.read(vm.exactPosition(), now, speed).toDouble()))
            }
            // It can still be moved while it's paused.
            while (!isPlaying) {
                lifecycle.awaitShown()
                at.value = layout.cursor(timing.scoreMs(vm.exactPosition().toDouble()))
                withTimeoutOrNull(PAUSED_MS) { snapshotFlow { isPlaying }.first { it } }
            }
        }
    }
    return at
}

/** Keeps the line being played near the top, with what's next in view. */
@Composable
private fun TurnPages(list: LazyListState, layout: SheetLayout, cursor: State<CursorAt?>, held: Boolean) {
    val top by remember(layout) { derivedStateOf { cursor.value?.top } }
    LaunchedEffect(layout, top, held) {
        val at = top?.takeIf { !held } ?: return@LaunchedEffect
        // Leaves the page alone while the user is looking around.
        if (list.isScrollInProgress) return@LaunchedEffect
        val piece = layout.pieces.indexOfLast { it.y <= at }.coerceAtLeast(0)
        val y = at.toInt() - layout.pieces[piece].y
        list.animateScrollToItem(piece, y - list.layoutInfo.viewportSize.height / 5)
    }
}

/** How much room the loop's controls have. [words] is whether it's enough to say what the number of bars is. */
class LoopRoom(val words: Boolean)

/** Playing, the speed and the loop, with [above] over them while something is being set up. With [moves], there are ways to move
 * through the song too. [bpm] is the tempo of a metronome that plays instead of a song. */
@Composable
fun PractiseControls(vm: MainViewModel, above: @Composable () -> Unit, moves: Boolean = false, bpm: Int? = null, loop: @Composable LoopRoom.(Practice) -> Unit) {
    val player by vm.player.state.collectAsStateWithLifecycle()
    val state by vm.practice.state.collectAsStateWithLifecycle()
    val practice = state?.practice ?: return
    val change = vm.practice::change
    val play = @Composable {
        FilledIconButton(onClick = vm.player::togglePlay) {
            val playing = player.isPlaying || state?.countingIn == true
            Icon(if (playing) EarshotIcons.Pause else EarshotIcons.Play, contentDescription = if (playing) "Pause" else "Play")
        }
    }
    val speed = @Composable { SpeedPicker(practice, state?.speed ?: practice.speed, bpm, change) }
    Column(Modifier.background(MaterialTheme.colorScheme.surfaceContainer).navigationBarsPadding().padding(8.dp)) {
        above()
        // The buttons sit closer than usual, so that they all fit beside each other on a phone.
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 40.dp) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val textSize = LocalDensity.current.fontScale
                val room = LoopRoom(words = maxWidth >= ROOM_FOR_BUTTONS + ROOM_FOR_WORDS * textSize)
                val across = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                val besideEachOther = maxWidth >= ROOM_FOR_BUTTONS + ROOM_FOR_NUMBERS * textSize
                val oneRow = maxWidth >= ROOM_FOR_BUTTONS + ROOM_FOR_WORDS * textSize + ROOM_FOR_MOVES
                val loopTools = @Composable { Row(verticalAlignment = Alignment.CenterVertically) { room.loop(practice) } }
                Column {
                    if (moves && !oneRow) MoveThrough(vm, player.durationMs, across)
                    if (besideEachOther) {
                        Row(across, Arrangement.SpaceBetween, Alignment.CenterVertically) {
                            play()
                            // On a wide screen, which may not be high, it all goes in one row.
                            if (moves && oneRow) MoveThrough(vm, player.durationMs, Modifier.weight(1f).padding(horizontal = 8.dp))
                            speed()
                            loopTools()
                        }
                    } else {
                        // Very large text needs two rows, each spread over the whole width.
                        Row(across, Arrangement.SpaceBetween, Alignment.CenterVertically) {
                            play()
                            speed()
                        }
                        Row(across, Arrangement.End, Alignment.CenterVertically) { LoopRoom(words = true).loop(practice) }
                    }
                }
            }
        }
    }
}

/** Moves through the song without leaving the screen, such as to hear a page turn or time a line again. */
@Composable
private fun MoveThrough(vm: MainViewModel, durationMs: Long, modifier: Modifier) {
    var position by remember { mutableLongStateOf(vm.exactPosition()) }
    var dragging by remember { mutableStateOf<Long?>(null) }
    val lifecycle = shownLifecycle()
    LaunchedEffect(vm) {
        while (true) {
            lifecycle.awaitShown()
            position = vm.exactPosition()
            delay(PAUSED_MS)
        }
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { vm.player.seekTo(0) }) { Icon(EarshotIcons.Previous, contentDescription = "Go to the start") }
        IconButton(onClick = { vm.player.seekTo(movedBy(-MOVE_MS, vm.exactPosition(), durationMs)) }) { Icon(EarshotIcons.Back5, contentDescription = "Back 5 seconds") }
        SeekLine(durationMs, position, emptyList(), { dragging = it }, vm.player::seekTo, Modifier.weight(1f).padding(horizontal = 4.dp))
        Text(formatPosition(dragging ?: position), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"), maxLines = 1)
        IconButton(onClick = { vm.player.seekTo(movedBy(MOVE_MS, vm.exactPosition(), durationMs)) }) { Icon(EarshotIcons.Forward5, contentDescription = "Forward 5 seconds") }
    }
}

/** Where moving by [byMs] gets to. It stops just before the end, as reaching it would start the song again. */
fun movedBy(byMs: Long, fromMs: Long, durationMs: Long): Long {
    val to = (fromMs + byMs).coerceAtLeast(0)
    return if (byMs < 0 || durationMs <= 0) to else to.coerceAtMost((durationMs - NEAR_END_MS).coerceAtLeast(fromMs))
}

@Composable
private fun LoopRoom.LoopedBars(vm: MainViewModel, timing: ScoreTiming, practice: Practice) {
    val change = vm.practice::change
    /** Loops from the start of one bar to the end of another, counting bars as they're played. */
    fun loop(from: Int, to: Int) {
        change { it.withParts(listOf(timing.songRange(from..to))) }
    }
    val start = practice.loopStartMs
    val end = practice.loopEndMs
    if (start == null || end == null) {
        TextButton(onClick = { timing.barAt(vm.exactPosition().toDouble()).let { loop(it, it) } }) { Text("Loop this bar") }
        return
    }
    val looped = timing.barsIn(start, end)
    val from = looped.first
    val to = looped.last
    val count = to - from + 1
    val bars = if (count == 1) "1 bar" else "$count bars"
    StepButton("Bars in the loop", more = false, enabled = to > from) { loop(from, to - 1) }
    Icon(EarshotIcons.Repeat, contentDescription = null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(
        if (words) bars else "$count",
        Modifier.padding(start = 4.dp).semantics { contentDescription = "Looping $bars" },
        style = MaterialTheme.typography.labelLarge,
        maxLines = 1,
    )
    StepButton("Bars in the loop", more = true, enabled = to < timing.bars.lastIndex) { loop(from, to + 1) }
    IconButton(onClick = { change { it.withParts(emptyList()) } }) { Icon(EarshotIcons.Close, contentDescription = "Stop looping") }
}

/** For when Earshot can't match the score to the song by itself, or gets it wrong. */
@Composable
private fun LiningUp(vm: MainViewModel, scores: ScoreViewModel, timing: ScoreTiming, onDone: () -> Unit) = Column(Modifier.padding(horizontal = 8.dp)) {
    var bar by rememberSaveable { mutableIntStateOf(1) }
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Line up with the song", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        TextButton(onClick = onDone) { Text("Done") }
    }
    TextButton(onClick = scores::listen, enabled = !scores.listening) { Text(if (scores.listening) "Listening…" else "Let Earshot find it") }
    Text("Or tap as a bar starts. Two bars far apart are enough for a steady song.", style = MaterialTheme.typography.bodySmall, color = quiet)
    Stepper("Bar", bar, 1..timing.bars.size, { bar = (bar + it).coerceIn(1, timing.bars.size) }, { bar = it })
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { scores.markBar(bar - 1, vm.exactPosition().toDouble()) }) { Text("Bar $bar starts now") }
        TextButton(onClick = { scores.shift(-NUDGE_MS) }) { Text("Earlier") }
        TextButton(onClick = { scores.shift(NUDGE_MS) }) { Text("Later") }
    }
}

private const val MOST_SKIPPED_SHOWN = 3

/** Many times more than a long tab has. Anything bigger is too much for Android to keep while the phone is turned. */
private const val MOST_TAB_TEXT = 100_000
private const val EXAMPLE = """e|-----------------|
B|-----------------|
G|---------0-------|
D|-----2-------2---|
A|-----------------|
E|-0---------------|"""
/** From here there's room beside the song's name for more buttons. */
const val WIDE_DP = 600

/** What the buttons under a score take up beside each other, and then the text between them at its usual size. */
private val ROOM_FOR_BUTTONS = 226.dp
private val ROOM_FOR_WORDS = 98.dp
private val ROOM_FOR_NUMBERS = 66.dp
/** Enough for moving through the song to go beside the rest. */
private val ROOM_FOR_MOVES = 320.dp
private const val MOVE_MS = 5_000L
private const val NEAR_END_MS = 1_000L
private const val LOOSE_MS = 20.0
private const val PAUSED_MS = 100L
private const val CATCH_UP_MS = 500L
private const val FRAME_MS = 16L
/** How near the top or bottom of the score a drag scrolls it. */
private val EDGE = 56.dp
private const val NUDGE_MS = 20.0
