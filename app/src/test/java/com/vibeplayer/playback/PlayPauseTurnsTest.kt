package com.vibeplayer.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayPauseTurnsTest {
    private fun turns(vararg paused: Boolean) = PlayPauseTurns().let { t -> paused.map(t::turned) }

    @Test
    fun `a player that plays already when the service starts to listen counts as a start`() {
        assertEquals(listOf(true, false, true, true), turns(false, false, true, false))
    }

    @Test
    fun `one that waits is no pause`() {
        assertEquals(listOf(false, true), turns(true, false))
    }
}
