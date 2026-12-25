package io.github.varunvf.player.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.ui.theme.EarshotTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h740dp")
class LongListTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val state = LazyListState()
    private val tapped = mutableListOf<Int>()

    /** Rows of two heights, as songs found by a note are taller. */
    private fun show(count: Int) = compose.setContent {
        EarshotTheme {
            LongList(Modifier.fillMaxSize(), state, letterAt = { ('A' + it * 26 / count).toString() }) {
                items(count) {
                    Text("Row $it", Modifier.fillMaxWidth().height(if (it % 7 == 0) 110.dp else 72.dp).clickable { tapped += it })
                }
            }
        }
    }

    private val handle get() = compose.onNodeWithTag(FAST_SCROLL_HANDLE)

    private fun swipe() = compose.onNode(hasScrollToNodeAction()).performTouchInput { swipeUp() }

    private fun dragHandle(by: Float) = handle.performTouchInput {
        down(center)
        repeat(10) { moveBy(Offset(0f, by / 10)) }
    }

    @Test
    fun handleReachesBothEnds() {
        show(300)
        handle.assertDoesNotExist()
        swipe()
        handle.assertIsDisplayed()

        val height = compose.onRoot().fetchSemanticsNode().size.height.toFloat()
        dragHandle(height)
        compose.onNodeWithText("Row 299").assertIsDisplayed()
        compose.onNodeWithText("Z").assertIsDisplayed()
        assertTrue(!state.canScrollForward)
        handle.performTouchInput { up() }
        compose.onNodeWithText("Z").assertDoesNotExist()

        dragHandle(-height)
        compose.onNodeWithText("Row 0").assertIsDisplayed()
        compose.onNodeWithText("A").assertIsDisplayed()
        assertEquals(0, state.firstVisibleItemScrollOffset)
        handle.performTouchInput { up() }
    }

    @Test
    fun handleStaysUnderTheFinger() {
        show(300)
        swipe()
        val before = handle.fetchSemanticsNode().positionInRoot.y
        dragHandle(400f)
        val dragged = handle.fetchSemanticsNode().positionInRoot.y
        assertEquals(before + 400f, dragged, 2f)
        // Letting go leaves it there too, as it now follows the list.
        handle.performTouchInput { up() }
        assertEquals(dragged, handle.fetchSemanticsNode().positionInRoot.y, 4f)
        assertTrue("${state.firstVisibleItemIndex}", state.firstVisibleItemIndex in 100..250)
    }

    @Test
    fun handleGoesAwayAndLeavesTheEdgeToTheRows() {
        show(300)
        swipe()
        val spot = handle.fetchSemanticsNode().boundsInRoot.center
        compose.mainClock.advanceTimeBy(3_000)
        handle.assertDoesNotExist()
        compose.onRoot().performTouchInput { click(spot) }
        assertEquals(1, tapped.size)
    }

    @Test
    fun shortListsHaveNoHandle() {
        show(20)
        swipe()
        assertTrue(state.firstVisibleItemIndex > 0)
        handle.assertDoesNotExist()
    }
}
