package io.github.varunvf.player.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.varunvf.player.data.GroupKind
import io.github.varunvf.player.data.Track

private enum class Screen {
    Library, Playlists, Favourites, Settings, // The main screens. See MainTab.
    NowPlaying, Folders, Review, Album, Artist, Genre, Folder, Playlist, AddSongs, SmartPlaylist, EditSmartPlaylist, SongInfo, Queue, Stage,
    Equaliser, Stats, YearReview, Intro, RemovedSongs, Score, Tuner, Metronome, EditLyrics, SyncLyrics, TypeLyrics,
    Chords, EnterChords, EditChordsText, MoveChords, AddRecording,
}

/** Opens the player with its practice tools. */
private const val PRACTICE = "practice"

/** A screen and what it shows: a song's or playlist's id, or the key of an album, artist or folder. */
private data class Route(val screen: Screen, val arg: String = "")

private val backStackSaver = listSaver<List<Route>, String>(
    save = { stack -> stack.flatMap { listOf(it.screen.name, it.arg) } },
    restore = { saved -> saved.chunked(2) { (screen, arg) -> Route(Screen.valueOf(screen), arg) } },
)

@Composable
fun EarshotRoot(vm: MainViewModel = viewModel()) {
    val setupDone by vm.setupDone.collectAsStateWithLifecycle()
    when (setupDone) {
        null -> Surface(Modifier.fillMaxSize()) {}
        false -> SetupFlow(vm)
        true -> MainFlow(vm)
    }
}

/** First run: ask before scanning. Nothing is imported without the user's say-so. */
@Composable
private fun SetupFlow(vm: MainViewModel) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    BackHandler(enabled = step > 0) { step-- }
    when (step) {
        0 -> IntroScreen(onContinue = { step = 1 })
        1 -> WelcomeScreen(vm, onScan = { step = 2 }, onSkip = vm::finishSetup)
        else -> FolderPickerScreen(vm, onCancel = { step = 1 }, onDone = vm::finishSetup, onSkip = vm::finishSetup)
    }
}

@Composable
private fun MainFlow(vm: MainViewModel) {
    var stack by rememberSaveable(stateSaver = backStackSaver) { mutableStateOf(listOf(Route(Screen.Library))) }
    val screenStates = rememberSaveableStateHolder()
    val hasChosenFolders by vm.hasChosenFolders.collectAsStateWithLifecycle()

    val open = { route: Route -> if (stack.last() != route) stack = stack + route }
    val back = {
        if (stack.size > 1) {
            screenStates.removeState(stack.last().toString())
            stack = stack.dropLast(1)
        }
    }
    val home = {
        stack.drop(1).forEach { screenStates.removeState(it.toString()) }
        stack = stack.take(1)
    }
    val openPlayer = { open(Route(Screen.NowPlaying)) }
    val openTuner = { song: Track -> open(Route(Screen.Tuner, song.id.toString())) }
    val scan = { open(Route(if (hasChosenFolders) Screen.Review else Screen.Folders)) }

    LaunchedEffect(Unit) { vm.checkOnOpen() }
    LaunchedEffect(vm.openingInfo) {
        vm.openingInfo?.let { open(Route(Screen.SongInfo, it.toString())) }
        vm.openingInfo = null
    }
    LaunchedEffect(vm.openingPlayer) {
        if (vm.openingPlayer && stack.last().screen != Screen.NowPlaying) openPlayer()
        vm.openingPlayer = false
    }
    LaunchedEffect(vm.openingPractice) {
        if (vm.openingPractice) open(Route(Screen.NowPlaying, PRACTICE))
        vm.openingPractice = false
    }
    LaunchedEffect(vm.openingScore) {
        vm.openingScore?.let { open(Route(Screen.Score, it.toString())) }
        vm.openingScore = null
    }
    LaunchedEffect(vm.openingRecordings) {
        vm.openingRecordings?.let { open(Route(Screen.AddRecording, it.toString())) }
        vm.openingRecordings = null
    }
    LaunchedEffect(vm.openingMovedScore) {
        vm.openingMovedScore?.let {
            home() // The score's own screen goes too, as the song has it now.
            open(Route(Screen.Score, it.toString()))
        }
        vm.openingMovedScore = null
    }
    LaunchedEffect(vm.openingChords) {
        vm.openingChords?.let { open(Route(Screen.Chords, it.toString())) }
        vm.openingChords = null
    }
    LaunchedEffect(vm.findingRestoredSongs) {
        if (vm.findingRestoredSongs) open(Route(Screen.Review))
        vm.findingRestoredSongs = false
    }
    // The player turns practice mode off with its tools, and this does when the player itself is closed.
    val mayPractise = stack.any { it.screen in practising }
    LaunchedEffect(mayPractise) { if (!mayPractise) vm.practice.close() }
    BackHandler(enabled = stack.size > 1) { back() }

    /** Library stays underneath, so Back from another main screen goes there first. */
    val pickTab = { tab: MainTab ->
        home()
        if (tab != MainTab.Library) stack = stack + Route(tab.screen)
    }

    AnimatedContent(
        targetState = stack.last(),
        transitionSpec = { transition(initialState.screen, targetState.screen) },
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        label = "Screen",
    ) { route ->
        val tab = MainTab.entries.firstOrNull { it.screen == route.screen }
        val bottomBar = @Composable { if (tab != null) MainBar(vm, tab, pickTab, openPlayer) }
        // Keeps each screen's scroll position and tab while another screen covers it.
        screenStates.SaveableStateProvider(route.toString()) {
            when (route.screen) {
                Screen.Library -> LibraryScreen(
                    vm,
                    bottomBar = bottomBar,
                    onOpenTuner = { open(Route(Screen.Tuner)) },
                    onOpenMetronome = { open(Route(Screen.Metronome)) },
                    onScan = scan,
                    onOpenGroup = { kind, key ->
                        val screen = when (kind) {
                            GroupKind.Albums -> Screen.Album
                            GroupKind.Artists -> Screen.Artist
                            GroupKind.Genres -> Screen.Genre
                            GroupKind.Folders -> Screen.Folder
                        }
                        open(Route(screen, key))
                    },
                )
                Screen.Playlists -> PlaylistsScreen(
                    vm,
                    bottomBar = bottomBar,
                    onOpen = { open(Route(Screen.Playlist, it.toString())) },
                    onOpenFavourites = { pickTab(MainTab.Favourites) },
                    onOpenSmart = { open(Route(Screen.SmartPlaylist, it.toString())) },
                    onNewSmart = { open(Route(Screen.EditSmartPlaylist, "0")) },
                )
                Screen.Favourites -> FavouritesScreen(vm, bottomBar = bottomBar)
                Screen.NowPlaying -> NowPlayingScreen(
                    vm,
                    onBack = back,
                    onOpenQueue = { open(Route(Screen.Queue)) },
                    onOpenScore = { open(Route(Screen.Score, it.id.toString())) },
                    onOpenChords = { open(Route(Screen.Chords, it.id.toString())) },
                    onOpenTuner = openTuner,
                    lyricsActions = LyricsActions(
                        onType = { open(Route(Screen.TypeLyrics, it.id.toString())) },
                        onEdit = { open(Route(Screen.EditLyrics, it.id.toString())) },
                        onSync = { open(Route(Screen.SyncLyrics, it.id.toString())) },
                    ),
                    practising = route.arg == PRACTICE,
                )
                Screen.Queue -> QueueScreen(vm, onBack = back)
                Screen.Score -> ScoreScreen(vm, route.arg.toLong(), onBack = back, onOpenTuner = openTuner, onAddRecording = { vm.openingRecordings = it.id })
                Screen.AddRecording -> AddRecordingScreen(vm, route.arg.toLong(), onBack = back)
                Screen.EditLyrics -> EditLyricsScreen(vm, route.arg.toLong(), tapAlong = false, onBack = back)
                Screen.SyncLyrics -> EditLyricsScreen(vm, route.arg.toLong(), tapAlong = true, onBack = back)
                Screen.TypeLyrics -> TypeLyricsScreen(vm, route.arg.toLong(), onBack = back)
                Screen.Chords -> ChordsScreen(
                    vm,
                    route.arg.toLong(),
                    ChordsActions(
                        onType = { open(Route(Screen.EnterChords, route.arg)) },
                        onEditText = { open(Route(Screen.EditChordsText, route.arg)) },
                        onMove = { open(Route(Screen.MoveChords, route.arg)) },
                        onTune = openTuner,
                    ),
                    onBack = back,
                )
                Screen.EnterChords -> EnterChordsScreen(vm, route.arg.toLong(), ChordsStart.New, onBack = back)
                Screen.EditChordsText -> EnterChordsScreen(vm, route.arg.toLong(), ChordsStart.Text, onBack = back)
                Screen.MoveChords -> EnterChordsScreen(vm, route.arg.toLong(), ChordsStart.Move, onBack = back)
                Screen.Settings -> SettingsScreen(
                    vm,
                    bottomBar = bottomBar,
                    onScan = scan,
                    onChooseFolders = { open(Route(Screen.Folders)) },
                    onOpenEqualiser = { open(Route(Screen.Equaliser)) },
                    onOpenStats = { open(Route(Screen.Stats)) },
                    onOpenIntro = { open(Route(Screen.Intro)) },
                    onOpenRemoved = { open(Route(Screen.RemovedSongs)) },
                )
                Screen.Folders -> FolderPickerScreen(vm, onCancel = back, onDone = home)
                Screen.Review -> ReviewScreen(
                    vm,
                    onBack = back,
                    onDone = home,
                    onChooseFolders = { open(Route(Screen.Folders)) },
                )
                Screen.Album -> GroupScreen(vm, GroupKind.Albums, route.arg, onBack = back, onOpenPlayer = openPlayer)
                Screen.Artist -> GroupScreen(vm, GroupKind.Artists, route.arg, onBack = back, onOpenPlayer = openPlayer)
                Screen.Genre -> GroupScreen(vm, GroupKind.Genres, route.arg, onBack = back, onOpenPlayer = openPlayer)
                Screen.Folder -> GroupScreen(vm, GroupKind.Folders, route.arg, onBack = back, onOpenPlayer = openPlayer)
                Screen.Playlist -> PlaylistScreen(
                    vm,
                    route.arg.toLong(),
                    onBack = back,
                    onOpenPlayer = openPlayer,
                    onAddSongs = { open(Route(Screen.AddSongs, route.arg)) },
                    onStage = { open(Route(Screen.Stage, route.arg)) },
                )
                Screen.AddSongs -> AddSongsScreen(vm, route.arg.toLong(), onBack = back)
                Screen.SmartPlaylist -> SmartPlaylistScreen(
                    vm,
                    route.arg.toLong(),
                    onBack = back,
                    onOpenPlayer = openPlayer,
                    onEdit = { open(Route(Screen.EditSmartPlaylist, route.arg)) },
                )
                Screen.EditSmartPlaylist -> EditSmartPlaylistScreen(vm, route.arg.toLong(), onBack = back)
                Screen.SongInfo -> SongInfoScreen(vm, route.arg.toLong(), onBack = back, onOpenPlayer = openPlayer, onOpenTuner = openTuner)
                Screen.Stage -> StageScreen(vm, route.arg.toLong(), onOpenTuner = openTuner, onBack = back)
                Screen.Tuner -> TunerScreen(vm, route.arg.toLongOrNull(), onBack = back)
                Screen.Metronome -> MetronomeScreen(vm, onBack = back)
                Screen.Intro -> IntroScreen(onBack = back)
                Screen.Equaliser -> EqualiserScreen(vm, onBack = back)
                Screen.Stats -> StatsScreen(
                    vm,
                    onBack = back,
                    onOpenPlayer = openPlayer,
                    onOpenYear = { open(Route(Screen.YearReview)) },
                )
                Screen.RemovedSongs -> RemovedSongsScreen(vm, onBack = back)
                Screen.YearReview -> YearReviewScreen(vm, onBack = back, onOpenPlayer = openPlayer)
            }
        }
    }

    AddToPlaylistDialog(vm)
    NoteEditor(vm)
    CoverChanger(vm)
    ImportedPlaylistDialog(vm)
}

private val MainTab.screen: Screen
    get() = when (this) {
        MainTab.Library -> Screen.Library
        MainTab.Playlists -> Screen.Playlists
        MainTab.Favourites -> Screen.Favourites
        MainTab.Settings -> Screen.Settings
    }

/** Screens that can have practice mode on, even with another screen on top of them. */
private val practising = setOf(Screen.NowPlaying, Screen.Score, Screen.SyncLyrics, Screen.Chords)

/** Screens that the player opens, and that go back to it. */
private val fromPlayer = setOf(Screen.Queue, Screen.Score, Screen.Tuner, Screen.EditLyrics, Screen.SyncLyrics, Screen.TypeLyrics, Screen.Chords)

/** The player slides up over the rest and back down. Main screens swap at once, and others fade. */
private fun transition(from: Screen, to: Screen): ContentTransform {
    val main = MainTab.entries.map { it.screen }
    return when {
        from in main && to in main -> EnterTransition.None togetherWith ExitTransition.None
        to == Screen.NowPlaying && from !in fromPlayer -> slideInVertically { it } togetherWith fadeOut(targetAlpha = 0.5f)
        from == Screen.NowPlaying && to !in fromPlayer ->
            (fadeIn(initialAlpha = 0.5f) togetherWith slideOutVertically { it }).apply { targetContentZIndex = -1f }
        else -> fadeIn(tween(180)) togetherWith fadeOut(tween(120))
    }
}
