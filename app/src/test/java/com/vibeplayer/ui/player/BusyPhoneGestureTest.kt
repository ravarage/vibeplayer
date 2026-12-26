package com.vibeplayer.ui.player

import android.view.ViewConfiguration
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
class BusyPhoneGestureTest {
    @get:Rule
    val compose = createComposeRule()

    private val seen = mutableListOf<String>()

    private fun touch(block: TouchInjectionScope.() -> Unit) = compose.onNodeWithTag("layer").performTouchInput(block)

    /** The finger goes down on the right half, and the app gets to see it only after [lateMs]. */
    private fun downSeenLate(lateMs: Long) {
        compose.setContent {
            GestureLayer(
                Modifier.fillMaxSize().testTag("layer"), durationMs = 600_000, onSingleTap = { seen += "tap" }, onSeekTo = { seen += "seek" },
                onHoldStart = { seen += "hold" }, onHoldEnd = { seen += "end" }
            )
        }
        compose.mainClock.autoAdvance = false
        touch { down(Offset(width * 0.7f, height / 2f)) }
        ShadowSystemClock.advanceBy(Duration.ofMillis(lateMs))
        touch { moveBy(Offset(1f, 0f)) }
    }

    @Test
    fun `a swipe that comes late is a swipe`() {
        downSeenLate(900)
        touch { moveBy(Offset(120f, 0f)); up() }
        compose.mainClock.advanceTimeBy(500)
        assertEquals(listOf("seek"), seen)
    }

    @Test
    fun `a tap that comes late is a tap`() {
        downSeenLate(900)
        touch { up() }
        compose.mainClock.advanceTimeBy(500)
        assertEquals(listOf("tap"), seen)
    }

    @Test
    fun `a finger that rests holds`() {
        downSeenLate(900)
        compose.mainClock.advanceTimeBy(100)
        assertEquals(listOf("hold"), seen)
        touch { up() }
        assertEquals(listOf("hold", "end"), seen)
    }

    @Test
    fun `a trembling finger holds too`() {
        downSeenLate(0)
        repeat(ViewConfiguration.getLongPressTimeout() / 10 + 5) {
            ShadowSystemClock.advanceBy(Duration.ofMillis(10))
            touch { moveBy(Offset(if (it % 2 == 0) 0.5f else -0.5f, 0f)) }
        }
        assertEquals(listOf("hold"), seen)
    }
}
