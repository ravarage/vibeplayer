package com.vibeplayer.ui.player

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LockedScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var unlocked = 0
    private val button get() = compose.onNodeWithTag("unlock")

    @Before
    fun show() = compose.setContent { LockedScreen { unlocked++ } }

    private fun pass(ms: Long) {
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    private fun hidden() {
        pass(4_000)
        button.assertDoesNotExist()
    }

    @Test
    fun `the button leaves the film and a touch brings it back`() {
        button.assertExists()
        hidden()
        compose.onRoot().performTouchInput { down(center); moveBy(Offset(200f, 0f)); up() }
        pass(500)
        button.performClick()
        assertEquals(1, unlocked)
        hidden()
    }

    @Test
    fun `back shows the button and does not leave the video`() {
        hidden()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        pass(500)
        button.assertExists()
        assertFalse(compose.activity.isFinishing)
        assertEquals(0, unlocked)
    }
}
