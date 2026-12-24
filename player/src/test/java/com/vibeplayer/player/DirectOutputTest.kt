package com.vibeplayer.player

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DirectOutputTest {
    private val phone = DeviceProfile("SM7325", "Adreno (TM) 642L", (1 shl 22) or (1 shl 12), mapOf(VideoFormat.HEVC to HwDecoder(true, 4096, 2304)))
    private val clip = ClipInfo(VideoFormat.HEVC, 24.0, 1920, 1080)

    @Before
    fun phone() = PlaybackTuning.install(phone, emptyMap())

    @After
    fun noPhone() = PlaybackTuning.install(null, emptyMap())

    private fun resolve(format: VideoFormat = VideoFormat.HEVC, clip: ClipInfo = this.clip, mode: PlaybackMode = PlaybackMode.EFFICIENT) =
        FormatProfileTable.resolve(format, mode, RendererSetting.AUTO, true, clip.copy(format = format), DecoderChoice.DIRECT)

    @Test
    fun `only what the hardware decodes, and not in Quality mode`() {
        val direct = resolve()
        assertEquals(DIRECT_VO, direct.vo)
        assertEquals(DecoderChoice.DIRECT, direct.decoder)
        assertNull("nothing to try out", direct.tuning)
        assertFalse(DIRECT_VO == resolve(VideoFormat.AV1).vo)
        assertFalse(DIRECT_VO == resolve(clip = clip.copy(width = 7680, height = 4320)).vo)
        assertFalse(DIRECT_VO == resolve(clip = clip.copy(dolbyVision = 5)).vo)
        assertEquals("gpu-next", resolve(mode = PlaybackMode.QUALITY).vo)
    }

    @Test
    fun `mpv gets no graphics options`() {
        val r = resolve()
        val config = PlaybackConfig(voOverride = r.vo, hwdecOverride = r.decodeMode.hwdec, formatProfile = r)
        assertTrue(config.isDirect)
        assertEquals("mediacodec", config.getOptionTable()["hwdec"])
        assertFalse(config.getOptionTable().keys.any { it == "gpu-api" || it == "gpu-context" || it == "profile" })
        assertFalse(config.sameSetup(config.copy(voOverride = "gpu")))
        assertEquals("opengl", config.copy(voOverride = "gpu").getOptionTable()["gpu-api"])
    }

    @Test
    fun `videos that need the graphics chip`() {
        assertNull(DirectOutput.problem(subtitleCodecs = listOf("ass", "subrip", null)))
        assertNull(DirectOutput.problem(rotate = 360, hwdec = "mediacodec"))
        assertNotNull(DirectOutput.problem(rotate = 90))
        assertNotNull(DirectOutput.problem(subtitleCodecs = listOf("subrip", "hdmv_pgs_subtitle")))
        assertNotNull(DirectOutput.problem(deinterlace = true))
        assertNotNull(DirectOutput.problem(pictureAdjusted = true))
        assertNotNull(DirectOutput.problem(shaders = true))
        assertNotNull(DirectOutput.problem(hwdec = "no"))
    }

    @Test
    fun `the picture keeps its shape`() {
        fun size(aspect: String?, w: Int = 1920, h: Int = 1080) = DirectOutput.size(aspect, w, h, 2400, 1080)
        assertEquals(1920 to 1080, size(null))
        assertEquals(1920 to 1080, size("fit"))
        assertEquals(2400 to 1350, size("crop"))
        assertEquals(2400 to 1080, size("stretch"))
        assertEquals(1440 to 1080, size("4:3"))
        assertEquals(2400 to 1004, size("fit", 1920, 803))
        assertEquals("not known yet", 2400 to 1080, size("fit", 0, 0))
        assertEquals(1080 to 608, DirectOutput.size("fit", 1920, 1080, 1080, 2400))
    }

    @Test
    fun `zoom and pan as in mpv`() {
        assertEquals(listOf(240, 0, 1920, 1080), DirectOutput.place("fit", 1920, 1080, 2400, 1080, ZoomArea()))
        assertEquals(listOf(-720, -540, 3840, 2160), DirectOutput.place("fit", 1920, 1080, 2400, 1080, ZoomArea(1.0)))
        assertEquals(listOf(-336, -756, 3840, 2160), DirectOutput.place("fit", 1920, 1080, 2400, 1080, ZoomArea(1.0, 0.1, -0.1)))
    }
}
