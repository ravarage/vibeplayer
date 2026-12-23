package com.vibeplayer.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackConfigTest {

    @Test
    fun `parses semicolon list and keeps commas inside values`() {
        val p = DebugMpvOptions.parse(" vd-queue-enable=yes; hwdec-extra-frames=12 ;vd-lavc-o=operating_rate=120,ndk_codec=1;")
        assertEquals(
            mapOf("vd-queue-enable" to "yes", "hwdec-extra-frames" to "12", "vd-lavc-o" to "operating_rate=120,ndk_codec=1"),
            p.options
        )
        assertEquals(emptyList<String>(), p.rejected)
    }

    @Test
    fun `unknown names and empty values are rejected`() {
        val p = DebugMpvOptions.parse("vd-queue-enabel=yes;framedrop=;=x;interpolation")
        assertEquals(emptyMap<String, String>(), p.options)
        assertEquals(listOf("vd-queue-enabel=yes", "framedrop=", "=x", "interpolation"), p.rejected)
        assertEquals(emptyMap<String, String>(), DebugMpvOptions.parse(null).options)
    }

    @Test
    fun `applied last and no default changes without them`() {
        val base = PlaybackConfig(mode = PlaybackMode.EFFICIENT, renderer = Renderer.GLES)
        val plain = base.getOptionTable()
        assertFalse(plain.containsKey("vd-queue-enable"))
        val withOpts = base.copy(debugMpvOptions = mapOf("hwdec-extra-frames" to "12", "profile" to "default")).getOptionTable()
        assertEquals("12", withOpts["hwdec-extra-frames"])
        assertEquals("default", withOpts["profile"])
        assertEquals(plain - "profile", withOpts - "profile" - "hwdec-extra-frames")
    }

    @Test
    fun `csv label has no commas`() {
        assertEquals("vd-lavc-o=a=1|b=2;framedrop=no", DebugMpvOptions.label(linkedMapOf("vd-lavc-o" to "a=1,b=2", "framedrop" to "no")))
    }

    @Test
    fun `gpu-next on OpenGL ES may fall back to gpu, Vulkan and gpu stay as they are`() {
        val quality = PlaybackConfig(mode = PlaybackMode.QUALITY)
        assertEquals("gpu-next,gpu", quality.copy(renderer = Renderer.GLES).voList)
        assertEquals("gpu-next", quality.copy(renderer = Renderer.VULKAN).voList)
        assertEquals("gpu", quality.copy(renderer = Renderer.GLES, voOverride = "gpu").voList)
    }

    @Test
    fun `a setup picked before the file could be read gives way to what was found later`() {
        fun found(format: VideoFormat, dolby: Int? = null) = FormatProfileTable.resolve(
            format, PlaybackMode.EFFICIENT, RendererSetting.AUTO, isVulkanAvailableForFormat = false, clip = ClipInfo(format, dolbyVision = dolby)
        )
        fun picked(from: ResolvedConfiguration) = PlaybackConfig(
            mode = PlaybackMode.EFFICIENT, renderer = from.renderer, voOverride = from.vo, hwdecOverride = from.decodeMode.hwdec, formatProfile = from
        )
        val unknown = picked(found(VideoFormat.OTHER))
        assertTrue(unknown.isOutdatedBy(found(VideoFormat.HEVC, dolby = 5)))
        assertTrue(picked(found(VideoFormat.HEVC)).isOutdatedBy(found(VideoFormat.HEVC, dolby = 5)))
        assertFalse(picked(found(VideoFormat.HEVC)).isOutdatedBy(found(VideoFormat.HEVC)))
        assertFalse(picked(found(VideoFormat.HEVC)).isOutdatedBy(found(VideoFormat.OTHER)))
        assertFalse("chosen by hand", unknown.copy(voOverride = "mediacodec_embed").isOutdatedBy(found(VideoFormat.HEVC)))
        assertFalse(PlaybackConfig(mode = PlaybackMode.QUALITY).isOutdatedBy(found(VideoFormat.HEVC)))
    }

    @Test
    fun `only a different setup needs a new engine, not a different format`() {
        val a = PlaybackConfig(mode = PlaybackMode.EFFICIENT, renderer = Renderer.GLES, voOverride = "gpu", hwdecOverride = "mediacodec")
        val hevc = FormatProfileTable.resolve(VideoFormat.HEVC, PlaybackMode.EFFICIENT, RendererSetting.AUTO, isVulkanAvailableForFormat = false)
        assertTrue(a.sameSetup(a.copy(formatProfile = hevc)))
        assertFalse(a.sameSetup(a.copy(hwdecOverride = "no")))
        assertFalse(a.sameSetup(a.copy(voOverride = "gpu-next")))
        assertFalse(a.sameSetup(a.copy(renderer = Renderer.VULKAN)))
    }
}
