package com.vibeplayer.ui.player

import com.vibeplayer.data.prefs.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerGestureSettingsTest {

    @Test
    fun appSettingsDefaultsMatchPlayerExpectations() {
        val settings = AppSettings()
        assertEquals(true, settings.gesturesEnabled)
        assertEquals(10, settings.skipSeconds)
        assertEquals(2.0, settings.holdSpeed, 0.0)
    }

    @Test
    fun gesturesDisabledSuppressesHold() {
        val gesturesEnabled = false
        val holdEnabled = true
        val holdAllowed = holdEnabled && gesturesEnabled
        val outcome = HoldGesture.classify(
            downX = 900f,
            width = 1000f,
            elapsedMs = 600,
            movedPx = 0f,
            touchSlopPx = 20f,
            longPressMs = 450,
            holdAllowed = holdAllowed
        )
        assertEquals(HoldGesture.Outcome.PENDING, outcome)
    }
}
