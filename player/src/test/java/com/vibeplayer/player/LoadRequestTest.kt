package com.vibeplayer.player

import org.junit.Assert.assertEquals
import org.junit.Test

class LoadRequestTest {
    @Test
    fun `a new file starts at its beginning and inherits nothing`() {
        assertEquals(
            listOf("speed=1.00", "sub-delay=${SyncDelay.toSeconds(0)}", "audio-delay=${SyncDelay.toSeconds(0)}"),
            LoadRequest("/a.mkv").startOptions()
        )
        assertEquals("/a.mkv", LoadRequest("/a.mkv").identity)
    }

    @Test
    fun `position, tracks, speed and delays of a known file`() {
        val options = LoadRequest("/a.mkv", startPositionMs = 61_250, audioTrackId = 2, subTrackId = 3, speed = 1.5, subDelayMs = -200).startOptions()
        assertEquals(listOf("start=61.250", "aid=2", "sid=3", "speed=1.50"), options.take(4))
        assertEquals("sub-delay=${SyncDelay.toSeconds(-200)}", options[4])
    }

    @Test
    fun `a track that is off stays off, whatever number it had`() {
        val options = LoadRequest("/a.mkv", audioTrackId = 2, audioEnabled = false, subTrackId = 3, subEnabled = false).startOptions()
        assertEquals(listOf("aid=no", "sid=no"), options.take(2))
    }

    @Test
    fun `numbers are written with a point in every language`() {
        val before = java.util.Locale.getDefault()
        java.util.Locale.setDefault(java.util.Locale.GERMANY)
        try {
            assertEquals(listOf("start=1.500", "speed=1.25"), LoadRequest("/a.mkv", startPositionMs = 1500, speed = 1.25).startOptions().take(2))
        } finally {
            java.util.Locale.setDefault(before)
        }
    }
}
