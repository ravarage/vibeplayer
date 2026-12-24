package com.vibeplayer.ui.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SeekBarTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `a video that ends while the finger is on the bar does not move the next one`() {
        var duration by mutableLongStateOf(100_000L)
        var position by mutableLongStateOf(10_000L)
        val finished = mutableListOf<Long>()
        var cancelled = 0
        compose.setContent {
            VideoSeekBar(position, duration, onSeekProgress = {}, onSeekFinished = { finished += it }, onSeekCancelled = { cancelled++ })
        }
        val bar = compose.onNodeWithContentDescription("Position")
        bar.performTouchInput { down(center); moveBy(Offset(width / 4f, 0f)) }
        compose.waitForIdle()
        duration = 0L
        position = 0L
        compose.waitForIdle()
        duration = 200_000L
        position = 20_000L
        compose.waitForIdle()
        bar.performTouchInput { up() }
        compose.waitForIdle()
        bar.assert(hasStateDescription("00:20"))
        assertEquals(emptyList<Long>(), finished)
        assertEquals("the controls may hide again", 1, cancelled)

        bar.performTouchInput { down(center); up() }
        compose.waitForIdle()
        assertEquals("a new touch counts", 100_000.0, finished.single().toDouble(), 5_000.0)
    }
}
