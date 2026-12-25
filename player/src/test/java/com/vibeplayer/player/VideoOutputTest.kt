package com.vibeplayer.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoOutputTest {
    private val mpv = FakeMpv()

    @Test
    fun `cover art is not a video`() {
        mpv.properties += mapOf("track-list/count" to 2L, "track-list/0/type" to "audio", "track-list/1/type" to "video", "track-list/1/albumart" to true)
        assertFalse(VideoOutput.hasTrack(mpv))
        mpv.properties["track-list/1/albumart"] = false
        assertTrue(VideoOutput.hasTrack(mpv))
        assertEquals(null, VideoOutput.dolbyVisionProfile(mpv))
        mpv.properties["track-list/1/dolby-vision-profile"] = 5L
        assertEquals(5, VideoOutput.dolbyVisionProfile(mpv))
    }

    @Test
    fun `the empty output is not a picture`() {
        assertFalse(VideoOutput.isUp(mpv))
        mpv.properties["current-vo"] = "null"
        assertFalse(VideoOutput.isUp(mpv))
        mpv.properties["current-vo"] = "gpu-next"
        assertTrue(VideoOutput.isUp(mpv))
    }
}
