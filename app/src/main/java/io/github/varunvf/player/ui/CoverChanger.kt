package io.github.varunvf.player.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import io.github.varunvf.player.data.CoverLoader.CoverSize
import io.github.varunvf.player.data.Track

/** Lets the user pick an image for [MainViewModel.changingCover]. Asks first if it has one already. */
@Composable
fun CoverChanger(vm: MainViewModel) {
    // Saved, because Android may close Earshot while the user looks through their photos.
    var choosingFor by rememberSaveable { mutableStateOf<Long?>(null) }
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { image ->
        val id = choosingFor
        if (id != null && image != null) vm.setCover(id, image)
        choosingFor = null
    }
    fun choose(track: Track) {
        vm.changingCover = null
        choosingFor = track.id
        picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
    }

    val track = vm.changingCover ?: return
    if (track.cover == null) {
        LaunchedEffect(track.id) { choose(track) }
        return
    }
    AlertDialog(
        onDismissRequest = { vm.changingCover = null },
        title = { Text("Change cover") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                CoverArt(track, size = 160.dp, corner = 20.dp, resolution = CoverSize.Full)
                Text("You chose this cover for ${track.title}. The song's file wasn't changed.")
            }
        },
        confirmButton = { TextButton(onClick = { choose(track) }) { Text("Choose another") } },
        dismissButton = {
            TextButton(onClick = {
                vm.changingCover = null
                vm.setCover(track.id, null)
            }) { Text("Remove") }
        },
    )
}
