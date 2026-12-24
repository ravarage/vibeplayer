package com.vibeplayer.ui.player

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import kotlinx.coroutines.delay
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SwipeSeekTest {
    @get:Rule
    val compose = createComposeRule()

    private var position = 60_000L
    private val seeks = ArrayList<Long>()

    private var locked by mutableStateOf(false)
    private var video by mutableStateOf("a.mkv")

    private fun show(durationMs: Long) = compose.setContent {
        GestureLayer(
            isLocked = locked, video = video,
            modifier = Modifier.fillMaxSize().testTag("layer"), durationMs = durationMs,
            getCurrentPositionMs = { position.also { delay(200) } }, // a busy engine
            onSeekTo = { seeks += it }, onSeekRelative = { delta, _ -> error("relative seek by $delta") }
        )
    }

    private fun swipe(pixels: Float, from: TouchInjectionScope.() -> Offset = { center }) {
        compose.onNodeWithTag("layer").performTouchInput {
            down(from())
            repeat(4) { moveBy(Offset(pixels / 4, 0f)) }
            up()
        }
        compose.mainClock.advanceTimeBy(500) // the answer comes after the finger is gone
        compose.waitForIdle()
    }

    @Test
    fun `a swipe goes to the place it shows, counted from where it began`() {
        show(durationMs = 600_000)
        swipe(100f)
        position = 300_000
        swipe(-100f)
        swipe(-10_000f)
        assertEquals(listOf(64_000L, 296_000L, 0L), seeks)
    }

    @Test
    fun `a swipe from the edge of the screen is Android's`() {
        show(durationMs = 600_000)
        swipe(100f) { Offset(3f, centerY) }
        swipe(-100f) { Offset(right - 3f, centerY) }
        assertEquals(emptyList<Long>(), seeks)
    }

    @Test
    fun `a swipe that the lock cuts off leaves nothing on the screen`() {
        show(durationMs = 600_000)
        compose.onNodeWithTag("layer").performTouchInput {
            down(center)
            repeat(4) { moveBy(Offset(25f, 0f)) }
        }
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("01:04", substring = true).assertExists()
        locked = true
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        compose.onNodeWithText("01:04", substring = true).assertDoesNotExist()
        assertEquals(emptyList<Long>(), seeks)
    }

    @Test
    fun `a swipe does not move the video that opens under the finger`() {
        show(durationMs = 600_000)
        compose.onNodeWithTag("layer").performTouchInput {
            down(center)
            repeat(4) { moveBy(Offset(25f, 0f)) }
        }
        compose.mainClock.advanceTimeBy(300)
        video = "b.mkv"
        compose.waitForIdle()
        compose.onNodeWithTag("layer").performTouchInput {
            moveBy(Offset(25f, 0f))
            up()
        }
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        swipe(100f)
        assertEquals("only the swipe on the new one", listOf(64_000L), seeks)
    }

    @Test
    fun `quick taps at one side skip further and further`() {
        val skips = ArrayList<Double>()
        var taps = 0
        compose.setContent {
            GestureLayer(modifier = Modifier.fillMaxSize().testTag("layer"), onSeekRelative = { s, _ -> skips += s }, onSingleTap = { taps++ })
        }
        repeat(3) { compose.onNodeWithTag("layer").performTouchInput { down(Offset(right - 60f, centerY)); up() } }
        compose.onNodeWithText("20", substring = true).assertExists()
        compose.onNodeWithTag("layer").performTouchInput { down(Offset(60f, centerY)); up() }
        assertEquals(listOf(10.0, 10.0), skips.take(2))
        assertEquals("the first tap, and the one on the other side", 2, taps)
    }

    @Test
    fun `a live stream stays where it is`() {
        show(durationMs = 0)
        swipe(100f)
        assertEquals(emptyList<Long>(), seeks)
    }
}
