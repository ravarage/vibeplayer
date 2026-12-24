package com.vibeplayer.player

import org.junit.Assert.assertEquals
import org.junit.Test

class MpvValueTest {
    @Test
    fun `a value means the same in every format mpv sends it in`() {
        assertEquals(listOf(true, true, true, false, false, false, false), listOf(true, 1L, "yes", false, 0L, "no", null).map(MpvValue::flag))
        assertEquals(listOf(1500L, 1500L, 2000L, 0L, 0L), listOf(1.5, "1.5", 2L, "none", null).map(MpvValue::millis))
        assertEquals(listOf(2, 2, null, null, null), listOf(2L, "2", "no", "auto", null).map(MpvValue::trackId))
    }
}
