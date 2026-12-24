package com.vibeplayer.player

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoRotationTest {
    @Test
    fun quarterTurnsSwapTheSides() {
        assertEquals(1080 to 1920, VideoRotation.displaySize(1920, 1080, 90))
        assertEquals(1080 to 1920, VideoRotation.displaySize(1920, 1080, 270))
        assertEquals(1080 to 1920, VideoRotation.displaySize(1920, 1080, -90))
    }

    @Test
    fun halfTurnsAndNoneKeepThem() {
        assertEquals(1920 to 1080, VideoRotation.displaySize(1920, 1080, 0))
        assertEquals(1920 to 1080, VideoRotation.displaySize(1920, 1080, 180))
        assertEquals(0 to 0, VideoRotation.displaySize(0, 0, 90))
    }

    @Test
    fun aClipFilmedUprightIsKnownAsUprightBeforeItIsLoaded() {
        val clip = ClipInfo(VideoFormat.H264_8BIT, width = 1920, height = 1080, rotation = 90)
        assertEquals(1080 to 1920, clip.shownSize)
        assertEquals(1920 to 1080, clip.copy(rotation = 0).shownSize)
        assertEquals(null, clip.copy(height = null).shownSize)
        assertEquals(null, clip.copy(width = 0).shownSize)
    }
}
