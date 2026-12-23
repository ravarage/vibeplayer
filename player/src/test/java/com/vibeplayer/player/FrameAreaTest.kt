package com.vibeplayer.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FrameAreaTest {
    @Test
    fun `black bars are left out`() {
        assertEquals(FrameArea(240, 0, 1920, 1080), FrameArea.of(2400, 1080, 240, 0, 240, 0))
    }

    @Test
    fun `a zoomed video covers the whole surface`() {
        assertEquals(FrameArea(0, 0, 2400, 1080), FrameArea.of(2400, 1080, -100, -200, -100, -200))
    }

    @Test
    fun `no surface, no area`() {
        assertNull(FrameArea.of(0, 0, 0, 0, 0, 0))
    }
}
