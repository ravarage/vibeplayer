package com.vibeplayer.ui.player

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DoubleTapTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `quick taps on one side skip that way each time, the first one shows the controls`() {
        val seen = mutableListOf<Any>()
        compose.setContent {
            GestureLayer(Modifier.fillMaxSize().testTag("layer"), skipSeconds = 15, onSingleTap = { seen += "tap" }, onSeekRelative = { s, _ -> seen += s })
        }
        fun tap(x: Float) = compose.onNodeWithTag("layer").performTouchInput {
            down(Offset(width * x, height / 2f))
            up()
        }
        compose.mainClock.autoAdvance = false // a streak ends by itself
        repeat(3) { tap(0.8f) }
        repeat(2) { tap(0.2f) }
        assertEquals(listOf("tap", 15.0, 15.0, "tap", -15.0), seen)
    }
}
