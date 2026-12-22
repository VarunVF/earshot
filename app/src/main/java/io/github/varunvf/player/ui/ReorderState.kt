package io.github.varunvf.player.ui

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos

/**
 * Drag to reorder in a LazyColumn. Rows that can move have a Long key; others, such as a
 * header, stay put. [onMove] is called while dragging, [onDrop] once at the end.
 */
class ReorderState(
    private val list: LazyListState,
    private val onMove: (from: Long, to: Long) -> Unit,
    private val onDrop: () -> Unit,
) {
    var draggedKey by mutableStateOf<Long?>(null)
        private set

    /** Where the top of the dragged row should be, in the list's own coordinates. */
    private var top by mutableFloatStateOf(0f)

    /** The layout the last move was based on. It's out of date until the list is laid out again. */
    private var usedLayout: LazyListLayoutInfo? = null

    fun start(key: Long) {
        val item = item(key) ?: return
        top = item.offset.toFloat()
        draggedKey = key
    }

    fun dragBy(dy: Float) {
        if (draggedKey == null) return
        top += dy
        moveIfNeeded()
    }

    fun end() {
        if (draggedKey == null) return
        onDrop()
        draggedKey = null
        usedLayout = null
    }

    /** How far to shift the dragged row from its place in the list so it stays under the finger. */
    fun draggedOffset(): Float = draggedKey?.let { item(it) }?.let { top - it.offset } ?: 0f

    /** Scrolls while the dragged row is held near the top or bottom. Runs until cancelled. */
    suspend fun scrollNearEdges() {
        while (true) {
            withFrameNanos { }
            val size = draggedKey?.let { item(it) }?.size ?: continue
            val layout = list.layoutInfo
            val above = layout.viewportStartOffset - top
            val below = top + size - (layout.viewportEndOffset - layout.afterContentPadding)
            val speed = when {
                above > 0 -> -above.coerceAtMost(size.toFloat())
                below > 0 -> below.coerceAtMost(size.toFloat())
                else -> continue
            }
            if (list.scrollBy(speed * 0.2f) != 0f) moveIfNeeded()
        }
    }

    private fun moveIfNeeded() {
        val key = draggedKey ?: return
        val layout = list.layoutInfo
        if (layout === usedLayout) return
        val dragged = item(key) ?: return
        val middle = top + dragged.size / 2f
        val target = layout.visibleItemsInfo.firstOrNull {
            it.key is Long && it.key != key && middle >= it.offset && middle < it.offset + it.size
        } ?: return
        usedLayout = layout
        // The list keeps its first visible row in place. If that row is moving, pin the position instead.
        if (dragged.index == list.firstVisibleItemIndex || target.index == list.firstVisibleItemIndex) {
            list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        }
        onMove(key, target.key as Long)
    }

    private fun item(key: Long): LazyListItemInfo? = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }
}
