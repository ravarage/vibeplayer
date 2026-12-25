package com.vibeplayer.playback

import android.media.MediaFormat
import com.vibeplayer.player.VideoFormat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowMediaExtractor
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.shadows.util.DataSource
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
class VideoFormatLookTest {
    private val app = RuntimeEnvironment.getApplication()

    @After
    fun reset() = ShadowMediaExtractor.reset()

    private fun file(path: String, mime: String) =
        ShadowMediaExtractor.addTrack(DataSource.toDataSource(path), MediaFormat.createVideoFormat(mime, 1920, 1080), ByteArray(0))

    @Test
    fun `the service does not open the file the player screen has just looked at`() {
        file("/a.mkv", "video/hevc")
        file("/b.mkv", "video/av01")
        assertEquals(VideoFormat.HEVC, VideoFormatDetector.detectClip(app, "/a.mkv").format)
        ShadowMediaExtractor.reset() // from here on opening one finds nothing
        assertEquals(VideoFormat.HEVC, VideoFormatDetector.detectClip(app, "/a.mkv").format)
        assertEquals("another file", VideoFormat.OTHER, VideoFormatDetector.detectClip(app, "/b.mkv").format)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(6))
        assertEquals("the file may be a new one by now", VideoFormat.OTHER, VideoFormatDetector.detectClip(app, "/a.mkv").format)
    }

    @Test
    fun `a look that found nothing is not remembered`() {
        assertEquals(VideoFormat.OTHER, VideoFormatDetector.detectClip(app, "/c.mkv").format)
        file("/c.mkv", "video/hevc")
        assertEquals(VideoFormat.HEVC, VideoFormatDetector.detectClip(app, "/c.mkv").format)
    }
}
