package com.vibeplayer.ui.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SpeedSheetTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `a late answer of the player is not what gets saved`() {
        var speed by mutableDoubleStateOf(1.0)
        val asked = mutableListOf<Double>()
        val saved = mutableListOf<Double>()
        compose.setContent { SpeedSheet(speed, onSpeedChanged = { asked += it }, onSpeedChangeFinished = { saved += it }, onDismiss = {}) }
        val slider = compose.onNodeWithContentDescription("Speed")
        slider.performTouchInput { down(center); moveBy(Offset(width / 8f, 0f)); moveBy(Offset(width / 8f, 0f)) }
        compose.waitForIdle()
        speed = asked.first()
        compose.waitForIdle()
        slider.performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(listOf(asked.last()), saved)
    }

    @Test
    fun `the step buttons say what they do`() {
        val saved = mutableListOf<Double>()
        compose.setContent { SpeedSheet(1.0, onSpeedChanged = {}, onSpeedChangeFinished = { saved += it }, onDismiss = {}) }
        compose.onNodeWithContentDescription("Slower").performClick()
        compose.onNodeWithContentDescription("Faster").performClick()
        assertEquals(listOf(0.9, 1.1), saved)
    }
}
