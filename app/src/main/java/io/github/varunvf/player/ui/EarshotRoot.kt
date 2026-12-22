package io.github.varunvf.player.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

private enum class Screen { Library, NowPlaying, Settings, Folders }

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
        WelcomeScreen(onScan = { step = 1 }, onSkip = vm::finishSetup)
    } else {
        FolderPickerScreen(vm, onCancel = { step = 0 }, onDone = vm::finishSetup)
    }
}

@Composable
private fun MainFlow(vm: MainViewModel) {
    var screen by rememberSaveable { mutableStateOf(Screen.Library) }
    BackHandler(enabled = screen != Screen.Library) { screen = Screen.Library }
    when (screen) {
        Screen.Library -> LibraryScreen(
            vm,
            onOpenPlayer = { screen = Screen.NowPlaying },
            onOpenSettings = { screen = Screen.Settings },
            onScan = { screen = Screen.Folders },
        )
        Screen.NowPlaying -> NowPlayingScreen(vm, onBack = { screen = Screen.Library })
        Screen.Settings -> SettingsScreen(vm, onBack = { screen = Screen.Library }, onScan = { screen = Screen.Folders })
        Screen.Folders -> FolderPickerScreen(vm, onCancel = { screen = Screen.Library }, onDone = { screen = Screen.Library })
    }
}
