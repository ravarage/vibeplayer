package com.vibeplayer.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayCommandsTest {
    private val play = listOf("set", "pause", "no")
    private val pause = listOf("set", "pause", "yes")

    @Test
    fun `play at the end starts the video over`() {
        assertEquals(listOf(listOf("seek", "0", "absolute+exact"), play), PlayCommands.toggle(paused = true, ended = true))
        assertEquals(2, PlayCommands.play(ended = true).size)
    }

    @Test
    fun `anywhere else it goes on where it stands`() {
        assertEquals(listOf(play), PlayCommands.toggle(paused = true, ended = false))
        assertEquals(listOf(play), PlayCommands.play(ended = null))
        assertEquals(listOf(pause), PlayCommands.toggle(paused = false, ended = false))
        assertEquals(listOf(pause), PlayCommands.toggle(paused = null, ended = null))
    }
}
