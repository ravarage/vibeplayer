package com.vibeplayer.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DecoderControlTest {
    private val mpv = FakeMpv()
    private var config = PlaybackConfig(mode = PlaybackMode.EFFICIENT, renderer = Renderer.GLES)
    private val decoder = DecoderControl { config }.apply { onNewHandle(config.getOptionTable()) }

    private fun open(software: Boolean = false, deinterlace: Boolean = false) {
        decoder.onNewFile(mpv, software, "a.mkv")
        decoder.deinterlace(mpv, deinterlace, whenOff = "auto")
    }

    @Test
    fun `a file that stalled decodes in software, the next one in hardware again`() {
        open(software = true)
        assertEquals("no", mpv.properties["hwdec"])
        assertTrue(decoder.forcedSoftware)
        open()
        assertEquals("mediacodec", mpv.properties["hwdec"])
        assertFalse(decoder.forcedSoftware)
    }

    @Test
    fun `the deinterlacer gets copied frames, and only while it is on`() {
        open(deinterlace = true)
        assertEquals("mediacodec-copy" to "yes", mpv.properties["hwdec"] to mpv.properties["deinterlace"])
        decoder.deinterlace(mpv, on = false, whenOff = "no")
        assertEquals("mediacodec" to "no", mpv.properties["hwdec"] to mpv.properties["deinterlace"])
        open(deinterlace = true)
        open()
        assertEquals("the next file", "mediacodec" to "auto", decoder.hwdec to mpv.properties["deinterlace"])
    }

    @Test
    fun `a large picture is not copied, for that file only and never after a stall`() {
        config = config.copy(hwdecOverride = "mediacodec-copy")
        decoder.onNewHandle(config.getOptionTable())
        open()
        decoder.leaveCopyBack(mpv)
        assertEquals("mediacodec", mpv.properties["hwdec"])
        open()
        assertEquals("mediacodec-copy", mpv.properties["hwdec"])
        open(software = true)
        decoder.leaveCopyBack(mpv)
        assertEquals("no", decoder.hwdec)
    }

    @Test
    fun `no clock hint for software or an unknown clip`() {
        open()
        assertNull(decoder.rateOption(mpv, null, null))
        open(software = true)
        assertNull(decoder.rateOption(mpv, ClipInfo(VideoFormat.HEVC, fps = 60.0, width = 3840, height = 2160), null))
    }
}
