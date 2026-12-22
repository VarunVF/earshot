package io.github.varunvf.player.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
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

private enum class Screen { Library, NowPlaying, Settings, Folders, Review, Album, Artist, Folder, Playlist, AddSongs, SmartPlaylist, EditSmartPlaylist, SongInfo, Queue, Stage, EditTags, Equaliser, Stats }

/** A screen and what it shows: a playlist's id, or the key of an album, artist or folder. */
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
    if (step == 0) {
        WelcomeScreen(vm, onScan = { step = 1 }, onSkip = vm::finishSetup)
    } else {
        FolderPickerScreen(vm, onCancel = { step = 0 }, onDone = vm::finishSetup)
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
    val scan = { open(Route(if (hasChosenFolders) Screen.Review else Screen.Folders)) }

    LaunchedEffect(Unit) { vm.checkOnOpen() }
    LaunchedEffect(vm.openingInfo) {
        vm.openingInfo?.let { open(Route(Screen.SongInfo, it.toString())) }
        vm.openingInfo = null
    }
    LaunchedEffect(vm.findingRestoredSongs) {
        if (vm.findingRestoredSongs) open(Route(Screen.Review))
        vm.findingRestoredSongs = false
    }
    BackHandler(enabled = stack.size > 1) { back() }

    val route = stack.last()
    // Keeps each screen's scroll position and tab while another screen covers it.
    screenStates.SaveableStateProvider(route.toString()) {
        when (route.screen) {
            Screen.Library -> LibraryScreen(
                vm,
                onOpenPlayer = openPlayer,
                onOpenSettings = { open(Route(Screen.Settings)) },
                onScan = scan,
                onOpenGroup = { kind, key ->
                    val screen = when (kind) {
                        GroupKind.Albums -> Screen.Album
                        GroupKind.Artists -> Screen.Artist
                        GroupKind.Folders -> Screen.Folder
                    }
                    open(Route(screen, key))
                },
                onOpenPlaylist = { open(Route(Screen.Playlist, it.toString())) },
                onOpenSmartPlaylist = { open(Route(Screen.SmartPlaylist, it.toString())) },
                onNewSmartPlaylist = { open(Route(Screen.EditSmartPlaylist, "0")) },
            )
            Screen.NowPlaying -> NowPlayingScreen(vm, onBack = back, onOpenQueue = { open(Route(Screen.Queue)) })
            Screen.Queue -> QueueScreen(vm, onBack = back)
            Screen.Settings -> SettingsScreen(
                vm,
                onBack = back,
                onScan = scan,
                onChooseFolders = { open(Route(Screen.Folders)) },
                onOpenEqualiser = { open(Route(Screen.Equaliser)) },
                onOpenStats = { open(Route(Screen.Stats)) },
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
            Screen.SongInfo -> SongInfoScreen(
                vm,
                route.arg.toLong(),
                onBack = back,
                onOpenPlayer = openPlayer,
                onEditTags = { open(Route(Screen.EditTags, route.arg)) },
            )
            Screen.EditTags -> EditTagsScreen(vm, route.arg.toLong(), onBack = back)
            Screen.Stage -> StageScreen(vm, route.arg.toLong(), onBack = back)
            Screen.Equaliser -> EqualiserScreen(vm, onBack = back)
            Screen.Stats -> StatsScreen(vm, onBack = back, onOpenPlayer = openPlayer)
        }
    }

    AddToPlaylistDialog(vm)
    ImportedPlaylistDialog(vm)
}
