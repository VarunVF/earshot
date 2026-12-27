package io.github.varunvf.player.ui

import android.net.Uri
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex

/** For picking pictures in the order that they're played. Phones that can't keep the order still let the user change it. */
@Composable
fun rememberPicturePicker(onPicked: (List<Uri>) -> Unit): ManagedActivityResultLauncher<PickVisualMediaRequest, List<Uri>> =
    rememberLauncherForActivityResult(PickMultipleVisualMedia()) { if (it.isNotEmpty()) onPicked(it) }

fun ManagedActivityResultLauncher<PickVisualMediaRequest, List<Uri>>.pick() =
    launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly, isOrderedSelection = true))

/**
 * Wide pictures, such as a line of tab each, one under another so that several can be read at once. They only move once
 * the song gets near the bottom. Tapping one goes there in the song.
 */
@Composable
fun PictureStack(scores: ScoreViewModel, place: PagePlace, broad: Float, high: Float, sharpness: Float, canScroll: Boolean, onTap: (Int) -> Unit) {
    val list = rememberLazyListState(place.page)
    LaunchedEffect(place.page, place.playing?.turn) {
        // Leaves the pictures alone while the user is looking around.
        if (!list.isScrollInProgress && !list.shows(place.page, place.count)) list.animateScrollToItem(place.page)
    }
    val playing = MaterialTheme.colorScheme.primary
    val open = MaterialTheme.colorScheme.outline
    LazyColumn(
        Modifier.fillMaxSize(),
        list,
        userScrollEnabled = canScroll,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        items(place.count) { page ->
            // A tall one among them is made to fit.
            val width = minOf(broad, high * place.shape(page))
            val isPlaying = place.playing?.page == page
            val mark = if (isPlaying) playing else if (place.page == page) open else null
            Side(scores, place, page, width, (width * sharpness).toInt(), mark, isPlaying, Modifier.clickable { onTap(page) })
        }
    }
}

/** Whether all of a page can be seen, and the one after it too. */
private fun LazyListState.shows(page: Int, count: Int): Boolean {
    val whole = layoutInfo.run {
        visibleItemsInfo.filter { it.offset >= viewportStartOffset && it.offset + it.size <= viewportEndOffset }.map { it.index }
    }
    return page in whole && (page == count - 1 || page + 1 in whole)
}

/** Goes to when a page is played: the time that's nearest, if it's more than once. Without one, it's only looked at. */
fun PagePlace.goTo(page: Int, vm: MainViewModel, scores: ScoreViewModel) {
    val turn = scores.turns.nearest(page, vm.exactPosition())
    if (turn == null) {
        turnTo(page)
    } else {
        vm.player.seekTo(turn.songMs)
        looking = null
    }
}

/** For putting the pictures in order, taking some out and adding more. Nothing changes until it's done. */
@Composable
fun PicturesDialog(scores: ScoreViewModel, place: PagePlace, onDone: () -> Unit) {
    var order by rememberSaveable(place.pages) { mutableStateOf(List(place.count) { it }) }
    val picker = rememberPicturePicker { scores.changePictures(order, it) }
    val list = rememberLazyListState()
    fun move(page: Int, to: Int): Boolean {
        if (to !in order.indices || page !in order) return false
        order = (order - page).toMutableList().apply { add(to, page) }
        return true
    }
    val reorder = remember(place.pages, list) { ReorderState(list, onMove = { from, to -> move(from.toInt(), order.indexOf(to.toInt())) }, onDrop = {}) }
    LaunchedEffect(reorder, reorder.draggedKey) { if (reorder.draggedKey != null) reorder.scrollNearEdges() }
    val thumbnailPx = with(LocalDensity.current) { THUMBNAIL_WIDTH.roundToPx() }

    Dialog(onDone, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.widthIn(max = 640.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Pictures", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = onDone) { Text("Cancel") }
                    TextButton(
                        onClick = {
                            if (order != List(place.count) { it }) scores.changePictures(order)
                            onDone()
                        },
                        // Without a song, they're all there is.
                        enabled = !scores.adding && (order.isNotEmpty() || !scores.isAlone),
                    ) { Text("Done") }
                }
                LazyColumn(Modifier.weight(1f).widthIn(max = 640.dp), list) {
                    itemsIndexed(order, key = { _, page -> page.toLong() }) { index, page ->
                        val dragged = reorder.draggedKey == page.toLong()
                        Row(
                            Modifier
                                .then(if (dragged) Modifier else Modifier.animateItem())
                                .zIndex(if (dragged) 1f else 0f)
                                .graphicsLayer { translationY = if (dragged) reorder.draggedOffset() else 0f }
                                .background(MaterialTheme.colorScheme.surface)
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp)
                                .semantics {
                                    customActions = listOf(
                                        CustomAccessibilityAction("Move up") { move(page, index - 1) },
                                        CustomAccessibilityAction("Move down") { move(page, index + 1) },
                                    )
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                Icons.Filled.DragHandle,
                                contentDescription = "Drag to reorder",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .pointerInput(page, reorder) {
                                        detectDragGestures(
                                            onDragStart = { reorder.start(page.toLong()) },
                                            onDrag = { change, amount ->
                                                change.consume()
                                                reorder.dragBy(amount.y)
                                            },
                                            onDragEnd = reorder::end,
                                            onDragCancel = reorder::end,
                                        )
                                    }
                                    .padding(vertical = 12.dp),
                            )
                            Text("${index + 1}", Modifier.widthIn(min = 24.dp))
                            val picture by produceState(scores.drawnPage(page, thumbnailPx), place.pages) { value = scores.drawPage(page, thumbnailPx) ?: value }
                            Box(Modifier.weight(1f).height(72.dp).semantics { contentDescription = "Page ${index + 1}" }, Alignment.CenterStart) {
                                picture?.let { Image(it.asImageBitmap(), contentDescription = null, Modifier.fillMaxSize(), Alignment.CenterStart, ContentScale.Fit) }
                            }
                            IconButton(onClick = { order = order - page }) { Icon(EarshotIcons.Close, contentDescription = "Remove page ${index + 1}") }
                        }
                    }
                    item {
                        TextButton(onClick = { picker.pick() }, Modifier.padding(horizontal = 8.dp), enabled = !scores.adding) {
                            Text(if (scores.adding) "Adding…" else "Add pictures")
                        }
                    }
                }
            }
        }
    }
}

private val THUMBNAIL_WIDTH = 240.dp
