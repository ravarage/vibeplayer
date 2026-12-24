package com.vibeplayer.ui.player

import com.vibeplayer.player.PlayerState
import com.vibeplayer.player.Track
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PipStartTest {
    private val playing = PlayerState(paused = false, tracks = listOf(Track(id = 1, type = "video")))

    @Test
    fun `leaving a playing video starts the mini player, a live stream too`() {
        assertTrue(PipHelper.startsByItself(playing.copy(durationMs = 60_000L)))
        assertTrue(PipHelper.startsByItself(playing.copy(durationMs = 0L)))
    }

    @Test
    fun `not while paused or before the video is open`() {
        assertFalse(PipHelper.startsByItself(playing.copy(paused = true)))
        assertFalse(PipHelper.startsByItself(PlayerState(paused = false)))
    }
}
