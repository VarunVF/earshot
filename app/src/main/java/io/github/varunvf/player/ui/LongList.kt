package io.github.varunvf.player.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * A LazyColumn with a handle on its right edge to drag through it quickly. The handle shows while
 * the list scrolls and for a moment after, and only if the list is several screens long.
 *
 * [letterAt] gives the letter that the item at an index is under, to show beside the handle as
 * it's dragged. It's null for items without one, or in a list that isn't in order of name.
 */
@Composable
fun LongList(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    letterAt: (Int) -> String? = { null },
    content: LazyListScope.() -> Unit,
) {
    Box(modifier) {
        LazyColumn(Modifier.fillMaxSize(), state = state, content = content)
        FastScroller(state, letterAt, Modifier.matchParentSize())
    }
}

@Composable
private fun FastScroller(list: LazyListState, letterAt: (Int) -> String?, modifier: Modifier) {
    // Where the finger has the handle, from 0 at the top to 1 at the bottom. Null when it isn't held.
    var held by remember(list) { mutableStateOf<Float?>(null) }
    var shown by remember(list) { mutableStateOf(false) }
    val isLong by remember(list) {
        derivedStateOf { list.layoutInfo.run { totalItemsCount > visibleItemsInfo.size * MIN_SCREENS } }
    }
    val active = held != null || list.isScrollInProgress
    LaunchedEffect(list, active) {
        if (!active) delay(LINGER_MS)
        shown = active
    }

    AnimatedVisibility(shown && isLong, modifier, enter = fadeIn(), exit = fadeOut()) {
        var track by remember { mutableStateOf<LayoutCoordinates?>(null) }
        var handle by remember { mutableStateOf<LayoutCoordinates?>(null) }
        fun handleTop(height: Int): Float = (held ?: list.scrolledFraction()) * (list.viewportHeight() - height).coerceAtLeast(0)

        // Screen readers scroll the list itself, so the handle isn't described to them.
        Box(Modifier.fillMaxSize().onPlaced { track = it }) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .offset { IntOffset(0, handleTop(HandleHeight.roundToPx()).roundToInt()) }
                    .onPlaced { handle = it }
                    .size(HandleWidth, HandleHeight)
                    // Stops a drag that starts here from being taken as Android's back swipe.
                    .systemGestureExclusion()
                    .testTag(FAST_SCROLL_HANDLE)
                    .pointerInput(list) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            down.consume()
                            held = list.scrolledFraction()
                            try {
                                drag(down.id) { change ->
                                    change.consume()
                                    // Measured against the track, because the handle itself moves.
                                    val y = track?.takeIf { it.isAttached }
                                        ?.let { t -> handle?.takeIf { it.isAttached }?.let { t.localPositionOf(it, change.position).y } }
                                        ?: return@drag
                                    val room = list.viewportHeight() - size.height
                                    if (room <= 0) return@drag
                                    val to = ((y - down.position.y) / room).coerceIn(0f, 1f)
                                    held = to
                                    list.jumpTo(to)
                                }
                            } finally {
                                held = null
                            }
                        }
                    }
                    .padding(start = HandleWidth - 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
                    .background(MaterialTheme.colorScheme.primary, CircleShape),
            )
            LetterBubble(
                list,
                letterAt,
                held = { held },
                Modifier.align(Alignment.TopEnd).offset {
                    val above = (BubbleSize - HandleHeight).roundToPx() / 2
                    IntOffset(-(HandleWidth + 8.dp).roundToPx(), (handleTop(HandleHeight.roundToPx()).roundToInt() - above).coerceAtLeast(0))
                },
            )
        }
    }
}

/** The letter of the row that the handle is level with. */
@Composable
private fun LetterBubble(list: LazyListState, letterAt: (Int) -> String?, held: () -> Float?, modifier: Modifier) {
    val currentLetterAt by rememberUpdatedState(letterAt)
    val letter by remember(list) {
        derivedStateOf {
            val total = list.layoutInfo.totalItemsCount
            held()?.takeIf { total > 0 }?.let { currentLetterAt((it * total).toInt().coerceAtMost(total - 1)) }
        }
    }
    letter?.let {
        Box(
            modifier.size(BubbleSize).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(it, style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }
}

private fun LazyListState.viewportHeight(): Int = layoutInfo.viewportSize.height

/** How many items are above and below the screen, counting the hidden part of one that's cut off. */
private fun LazyListState.hiddenItems(): Pair<Float, Float> {
    val layout = layoutInfo
    val first = layout.visibleItemsInfo.firstOrNull() ?: return 0f to 0f
    val last = layout.visibleItemsInfo.last()
    val cutAbove = (layout.viewportStartOffset - first.offset).toFloat() / first.size.coerceAtLeast(1)
    val cutBelow = (last.offset + last.size - layout.viewportEndOffset).toFloat() / last.size.coerceAtLeast(1)
    return first.index + cutAbove.coerceIn(0f, 1f) to layout.totalItemsCount - 1 - last.index + cutBelow.coerceIn(0f, 1f)
}

/** How far down the list is, from 0 at the top to 1 at the very end. */
private fun LazyListState.scrolledFraction(): Float {
    val (above, below) = hiddenItems()
    return if (above + below <= 0f) 0f else above / (above + below)
}

/** The opposite of [scrolledFraction]. */
private fun LazyListState.jumpTo(fraction: Float) {
    val total = layoutInfo.totalItemsCount
    if (total == 0) return
    if (fraction >= 1f) return requestScrollToItem(total - 1) // Stops at the end of the list.
    val (above, below) = hiddenItems()
    val top = fraction * (above + below)
    val index = top.toInt().coerceAtMost(total - 1)
    val size = layoutInfo.visibleItemsInfo.run { firstOrNull { it.index == index }?.size ?: (sumOf { it.size } / size.coerceAtLeast(1)) }
    requestScrollToItem(index, ((top - index) * size).roundToInt())
}

const val FAST_SCROLL_HANDLE = "fast scroll handle"

private const val MIN_SCREENS = 3
private const val LINGER_MS = 1_500L

/** Wider than what's drawn, to be easy to grab. It stops short of the dots of a song's menu. */
private val HandleWidth = 32.dp
private val HandleHeight = 56.dp
private val BubbleSize = 64.dp
