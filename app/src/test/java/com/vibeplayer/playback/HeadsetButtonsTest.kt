package com.vibeplayer.playback

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HeadsetButtonsTest {
    private val skips = mutableListOf<Int>()
    private var on = true
    private val buttons = HeadsetButtons({ on }, { skips += it })

    private fun press(code: Int) = buttons.handle(KeyEvent(KeyEvent.ACTION_DOWN, code)) to buttons.handle(KeyEvent(KeyEvent.ACTION_UP, code))

    @Test
    fun `next and previous jump once for each press`() {
        assertEquals(true to true, press(KeyEvent.KEYCODE_MEDIA_NEXT))
        assertEquals(true to true, press(KeyEvent.KEYCODE_MEDIA_PREVIOUS))
        assertEquals(listOf(1, -1), skips)
    }

    @Test
    fun `other buttons, and all of them when switched off, are left to the session`() {
        assertFalse(buttons.handle(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)))
        assertFalse(buttons.handle(null))
        on = false
        assertEquals(false to false, press(KeyEvent.KEYCODE_MEDIA_NEXT))
        assertTrue(skips.isEmpty())
    }
}
