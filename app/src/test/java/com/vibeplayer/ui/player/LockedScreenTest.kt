package com.vibeplayer.ui.player

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.AccessibilityManager
import androidx.compose.ui.platform.LocalAccessibilityManager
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

    /** Android's "Time to take action", 0 when the user left it alone. */
    private var askedForMs by mutableLongStateOf(0L)

    @Before
    fun show() = compose.setContent {
        val time = object : AccessibilityManager {
            override fun calculateRecommendedTimeoutMillis(
                originalTimeoutMillis: Long, containsIcons: Boolean, containsText: Boolean, containsControls: Boolean
            ) = maxOf(originalTimeoutMillis, askedForMs)
        }
        CompositionLocalProvider(LocalAccessibilityManager provides time) { LockedScreen { unlocked++ } }
    }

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
    fun `it stays as long as the user asked Android for`() {
        askedForMs = 10_000
        compose.waitForIdle()
        pass(9_000)
        button.assertExists()
        pass(2_000)
        button.assertDoesNotExist()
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
