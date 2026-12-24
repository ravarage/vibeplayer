package com.vibeplayer.playback

import androidx.media3.common.Player
import com.vibeplayer.player.PlayerState
import com.vibeplayer.player.Track
import org.junit.Assert.assertEquals
import org.junit.Test

class SessionStateTest {
    private val open = PlayerState(paused = false, tracks = listOf(Track(id = 1, type = "video")))

    private fun of(state: PlayerState, hasVideo: Boolean = true) = VibePlayerAdapter.playbackState(state, hasVideo)

    @Test
    fun `a live stream without a length plays`() {
        assertEquals(Player.STATE_READY, of(open.copy(durationMs = 0L)))
        assertEquals(Player.STATE_READY, of(open.copy(durationMs = 60_000L)))
    }

    @Test
    fun `opening and buffering, the end, a failure, nothing`() {
        assertEquals(Player.STATE_BUFFERING, of(PlayerState(opening = true)))
        assertEquals(Player.STATE_BUFFERING, of(open.copy(buffering = true)))
        assertEquals(Player.STATE_ENDED, of(open.copy(eof = true)))
        assertEquals(Player.STATE_IDLE, of(open.copy(error = "no such file")))
        assertEquals(Player.STATE_IDLE, of(PlayerState(), hasVideo = false))
    }
}
