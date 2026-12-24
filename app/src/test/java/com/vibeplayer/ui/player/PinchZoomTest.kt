package com.vibeplayer.ui.player

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PinchZoomTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `the first pinch in a new video starts in the middle`() {
        val zoom = MutableStateFlow(0.0)
        var pan = 0.0
        compose.setContent {
            GestureLayer(
                modifier = Modifier.fillMaxSize().testTag("layer"), isLocked = false, zoomState = zoom,
                onZoomChange = { zoom.value = it }, onZoomCommit = { zoom.value = it },
                onPanChange = { x, _ -> pan = x }, onPanCommit = { x, _ -> pan = x }
            )
        }
        fun pinch(shift: Float) {
            compose.onNodeWithTag("layer").performTouchInput {
                down(0, center - Offset(30f, 0f))
                down(1, center + Offset(30f, 0f))
                move()
                repeat(4) {
                    updatePointerBy(0, Offset(-15f + shift, 0f))
                    updatePointerBy(1, Offset(15f + shift, 0f))
                    move()
                }
                up(0)
                up(1)
            }
            compose.waitForIdle()
        }
        pinch(shift = 20f)
        assertTrue("zoom=${zoom.value} pan=$pan", zoom.value > 0.5 && pan > 0.05)

        zoom.value = 0.0 // the engine, for the next file
        compose.waitForIdle()
        pinch(shift = 0f)
        assertEquals(0.0, pan, 0.001)
    }
}
