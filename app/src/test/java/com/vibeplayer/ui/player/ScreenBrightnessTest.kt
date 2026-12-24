package com.vibeplayer.ui.player

import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ScreenBrightnessTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun system(value: Int) = Settings.System.putInt(compose.activity.contentResolver, Settings.System.SCREEN_BRIGHTNESS, value)

    @Test
    fun `a swipe goes on from what the screen shows`() {
        val set = mutableListOf<Float>()
        compose.setContent {
            GestureLayer(
                Modifier.fillMaxSize().testTag("layer"), currentBrightness = { ScreenBrightness.current(compose.activity) },
                onBrightnessChanged = { set += it }
            )
        }
        system(14) // about 5 %
        compose.onNodeWithTag("layer").performTouchInput {
            down(Offset(width * 0.25f, height * 0.6f))
            repeat(4) { moveBy(Offset(0f, -height * 0.05f)) }
            up()
        }
        compose.waitForIdle()
        assertTrue("$set", set.isNotEmpty() && set.first() < 0.15f && set.last() in 0.1f..0.3f)
    }

    @Test
    fun `the player's own brightness counts first`() {
        system(200)
        compose.runOnUiThread { compose.activity.window.attributes = compose.activity.window.attributes.apply { screenBrightness = 0.3f } }
        assertEquals(0.3f, ScreenBrightness.current(compose.activity), 0.001f)
    }

    @Test
    fun `numbers of Android's setting`() {
        assertEquals(0f, ScreenBrightness.ofSystem(1), 0f)
        assertEquals(1f, ScreenBrightness.ofSystem(255), 0f)
        assertEquals("another scale", 0.5f, ScreenBrightness.ofSystem(2047), 0f)
        assertEquals("not there", 0.5f, ScreenBrightness.ofSystem(-1), 0f)
    }
}
