package com.vibeplayer.ui.player

import com.vibeplayer.data.prefs.AppSettings
import com.vibeplayer.player.ClipInfo
import com.vibeplayer.player.DecoderChoice
import com.vibeplayer.player.DeviceProfile
import com.vibeplayer.player.FormatProfileTable
import com.vibeplayer.player.HwDecoder
import com.vibeplayer.player.PlaybackMode
import com.vibeplayer.player.PlaybackTuning
import com.vibeplayer.player.RendererSetting
import com.vibeplayer.player.VideoFormat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DecoderControlsTest {
    private val phone = DeviceProfile("SM8550", "Adreno (TM) 740", 0, mapOf(VideoFormat.HEVC to HwDecoder(true, 4096, 2176)))

    @After
    fun reset() = PlaybackTuning.install(null, emptyMap())

    private fun controls(
        hwdec: String, choice: DecoderChoice = DecoderChoice.AUTO, format: VideoFormat = VideoFormat.HEVC, large: Boolean = false,
        quality: Boolean = false, dolby: Int? = null
    ): DecoderControls? {
        PlaybackTuning.install(phone, emptyMap())
        val config = FormatProfileTable.resolve(
            format, if (quality) PlaybackMode.QUALITY else PlaybackMode.EFFICIENT, RendererSetting.AUTO, false,
            ClipInfo(format, 24.0, 1920, 1080, dolbyVision = dolby), choice
        )
        return DecoderControls.of(hwdec, config, format, large, phone) {}
    }

    @Test
    fun `every way where the hardware decodes`() {
        assertEquals(DecoderChoice.entries, controls("mediacodec")?.options)
        assertEquals(DecoderChoice.AUTO, controls("mediacodec")?.selected)
        assertEquals(DecoderChoice.COPY, controls("mediacodec-copy", DecoderChoice.COPY)?.selected)
        assertEquals(DecoderChoice.entries, controls("mediacodec-copy", DecoderChoice.COPY)?.options)
        assertEquals(DecoderChoice.SOFTWARE, controls("no", DecoderChoice.SOFTWARE)?.selected)
        assertEquals(DecoderChoice.DIRECT, controls("mediacodec", DecoderChoice.DIRECT)?.selected)
    }

    @Test
    fun `no copying where it changes nothing or is too slow`() {
        val two = listOf(DecoderChoice.AUTO, DecoderChoice.SOFTWARE)
        val withoutCopy = listOf(DecoderChoice.AUTO, DecoderChoice.DIRECT, DecoderChoice.SOFTWARE)
        assertEquals(withoutCopy, controls("mediacodec-copy")?.options)
        assertEquals(withoutCopy, controls("mediacodec", large = true)?.options)
        assertEquals(two, controls("mediacodec-copy", quality = true)?.options)
    }

    @Test
    fun `no choice without a hardware decoder or with dolby vision 5`() {
        assertNull(controls("no", format = VideoFormat.AV1))
        assertNull(controls("no", dolby = 5))
        assertNull(controls("no", DecoderChoice.SOFTWARE, dolby = 5))
    }

    @Test
    fun `a format has one choice in the settings`() {
        val copied = AppSettings().withDecoder(VideoFormat.HEVC, DecoderChoice.COPY)
        assertEquals(DecoderChoice.COPY, copied.decoderFor(VideoFormat.HEVC))
        val software = copied.withDecoder(VideoFormat.HEVC, DecoderChoice.SOFTWARE)
        assertEquals(DecoderChoice.SOFTWARE, software.decoderFor(VideoFormat.HEVC))
        assertEquals(AppSettings(), software.withDecoder(VideoFormat.HEVC, DecoderChoice.AUTO))
    }
}
