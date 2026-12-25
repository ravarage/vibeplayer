package com.vibeplayer.player

import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DevicePolicyTest {
    private val fourK = HwDecoder(tenBit = true, maxWidth = 4096, maxHeight = 2176)
    private val threeCodecs = mapOf(VideoFormat.H264_8BIT to fourK.copy(tenBit = false), VideoFormat.HEVC to fourK, VideoFormat.VP9 to fourK)
    private val withAv1 = threeCodecs + (VideoFormat.AV1 to HwDecoder(true, 8192, 4320))

    private val redwood = DeviceProfile("SM7325", "Adreno (TM) 642L", (1 shl 22) or (1 shl 12), threeCodecs)
    private val gen2 = DeviceProfile("SM8550", "Adreno (TM) 740", (1 shl 22) or (3 shl 12), withAv1)
    private val dimensity = DeviceProfile("MT6893Z/CZA", "Mali-G77 MC9", (1 shl 22) or (3 shl 12), withAv1)
    private val sd845 = DeviceProfile("SDM845", "Adreno (TM) 630", (1 shl 22) or (1 shl 12), threeCodecs)

    private val fhd = ClipInfo(VideoFormat.AV1, 24.0, 1920, 1080)
    private val uhd = ClipInfo(VideoFormat.HEVC, 60.0, 3840, 2160, tenBit = true)

    private val shipped = File("src/main/assets/format_table.json").readText()

    @Before
    fun defaultTable() {
        FormatProfileTable.install(shipped, "another-driver")
    }

    @After
    fun reset() {
        PlaybackTuning.install(null, emptyMap())
        FormatProfileTable.resetToBuiltIn()
    }

    private fun resolve(
        device: DeviceProfile, format: VideoFormat, clip: ClipInfo? = fhd.copy(format = format), decoder: DecoderChoice = DecoderChoice.AUTO,
        mode: PlaybackMode = PlaybackMode.EFFICIENT, renderer: RendererSetting = RendererSetting.AUTO, vulkan: Boolean = true
    ): ResolvedConfiguration {
        PlaybackTuning.install(device, PlaybackTuning.samples)
        return FormatProfileTable.resolve(format, mode, renderer, vulkan, clip, decoder)
    }

    private fun ResolvedConfiguration.setup() = Triple(decodeMode, renderer, vo)

    private val direct = Triple(DecodeMode.MEDIACODEC_ZERO_COPY, Renderer.GLES, "gpu")

    @Test
    fun `av1 uses the hardware decoder where the phone has one`() {
        assertEquals(direct, resolve(gen2, VideoFormat.AV1).setup())
        assertEquals("h264,hevc,vp9,av1", PlaybackConfig().getOptionTable()["hwdec-codecs"])
        assertEquals(direct, resolve(dimensity, VideoFormat.AV1).setup())
    }

    @Test
    fun `av1 stays on dav1d where the phone has no decoder`() {
        assertEquals(Triple(DecodeMode.SOFTWARE, Renderer.VULKAN, "gpu"), resolve(redwood, VideoFormat.AV1).setup())
        assertEquals("h264,hevc,vp9", PlaybackConfig().getOptionTable()["hwdec-codecs"])
        // Vulkan 1.1 is stated: OpenGL ES first, Vulkan only if that stutters (the driver may be newer).
        assertEquals(Triple(DecodeMode.SOFTWARE, Renderer.GLES, "gpu"), resolve(sd845, VideoFormat.AV1).setup())
    }

    @Test
    fun `a clip beyond the hardware decoder is decoded in software`() {
        val eightBitOnly = gen2.copy(decoders = mapOf(VideoFormat.HEVC to HwDecoder(false, 1920, 1088)))
        assertEquals(DecodeMode.SOFTWARE, resolve(eightBitOnly, VideoFormat.HEVC, fhd.copy(format = VideoFormat.HEVC, tenBit = true)).decodeMode)
        assertEquals(DecodeMode.SOFTWARE, resolve(eightBitOnly, VideoFormat.HEVC, uhd.copy(tenBit = false)).decodeMode)
        val upright = ClipInfo(VideoFormat.HEVC, 30.0, 1080, 1920)
        assertEquals(DecodeMode.MEDIACODEC_ZERO_COPY, resolve(eightBitOnly, VideoFormat.HEVC, upright).decodeMode)
    }

    @Test
    fun `the measured chip keeps every measured row`() {
        val clip = ClipInfo(VideoFormat.OTHER, 24.0, 1920, 1080)
        for (format in VideoFormat.entries) for (vulkan in listOf(true, false)) for (mode in PlaybackMode.entries) for (setting in RendererSetting.entries) {
            for (size in listOf(clip, clip.copy(width = 3840, height = 2160))) {
                PlaybackTuning.install(null, emptyMap())
                val before = FormatProfileTable.resolve(format, mode, setting, vulkan, size.copy(format = format))
                assertEquals("$format $vulkan $mode $setting", before.setup(), resolve(redwood, format, size.copy(format = format), mode = mode, renderer = setting, vulkan = vulkan).setup())
            }
        }
    }

    @Test
    fun `light software decoding comes last and never for av1`() {
        val tried = mutableListOf<FormatProfile>()
        repeat(4) {
            val r = resolve(dimensity, VideoFormat.H264_10BIT)
            tried += r.profile
            PlaybackTuning.record(r.tuning!!.case, r.tuning.candidate, 2000, 400)
        }
        assertEquals(listOf(false, false, false, true), tried.map { it.light })
        assertEquals(tried.first().copy(light = true, reason = tried.last().reason), tried.last())
        val none = gen2.copy(decoders = threeCodecs)
        val fhdAv1 = DevicePolicy.candidates(none, VideoFormat.AV1, fhd, tried.first(), vulkanAvailable = true, decoder = DecoderChoice.AUTO)
        assertFalse(fhdAv1.any { it.light })
    }

    @Test
    fun `h264 zero-copy is never tried on the chip where it stalls`() {
        repeat(4) {
            val r = resolve(redwood, VideoFormat.H264_8BIT)
            assertEquals(DecodeMode.MEDIACODEC_COPY, r.decodeMode)
            PlaybackTuning.recordFailure(r.tuning!!.case, r.tuning.candidate)
        }
    }

    @Test
    fun `no trials with a measured driver, in quality mode or with a chosen renderer`() {
        assertTrue(resolve(gen2, VideoFormat.HEVC).tuning != null)
        assertNull(resolve(gen2, VideoFormat.HEVC, mode = PlaybackMode.QUALITY).tuning)
        assertNull(resolve(gen2, VideoFormat.HEVC, renderer = RendererSetting.GLES).tuning)
        FormatProfileTable.install(shipped, "c0b92d25178c8b21")
        assertNull(resolve(redwood, VideoFormat.AV1).tuning)
    }

    @Test
    fun `old formats use software until the hardware is chosen`() {
        val phone = gen2.copy(decoders = threeCodecs + (VideoFormat.MPEG2 to HwDecoder(false, 1920, 1088)))
        val sd = ClipInfo(VideoFormat.MPEG2, 25.0, 720, 576)
        fun codecs(r: ResolvedConfiguration) =
            PlaybackConfig(hwdecOverride = r.decodeMode.hwdec, formatProfile = r).getOptionTable().getValue("hwdec-codecs").split(',')
        for (mode in PlaybackMode.entries) {
            val auto = resolve(phone, VideoFormat.MPEG2, sd, mode = mode)
            assertEquals(DecodeMode.SOFTWARE, auto.decodeMode)
            assertFalse("mpeg2video" in codecs(auto))
            val chosen = resolve(phone, VideoFormat.MPEG2, sd, mode = mode, decoder = DecoderChoice.COPY)
            assertEquals(DecodeMode.MEDIACODEC_COPY, chosen.decodeMode)
            assertTrue("mpeg2video" in codecs(chosen))
            // This phone has none for VP8.
            assertEquals(DecodeMode.SOFTWARE, resolve(phone, VideoFormat.VP8, sd, mode = mode, decoder = DecoderChoice.COPY).decodeMode)
        }
    }

    @Test
    fun `software can be chosen for every format`() {
        for (device in listOf(redwood, gen2, dimensity, sd845)) for (format in DevicePolicy.HARDWARE_FORMATS + VideoFormat.OTHER) {
            for (mode in PlaybackMode.entries) {
                val r = resolve(device, format, decoder = DecoderChoice.SOFTWARE, mode = mode)
                assertEquals(DecodeMode.SOFTWARE, r.decodeMode)
                assertEquals(DecoderChoice.SOFTWARE, r.decoder)
            }
        }
    }

    @Test
    fun `a software choice also holds for files whose format is found out later`() {
        PlaybackTuning.install(gen2, emptyMap())
        PlaybackConfig.softwareForUnknown = setOf(VideoFormat.H264_8BIT, VideoFormat.AV1)
        try {
            assertEquals("hevc,vp9", PlaybackConfig().getOptionTable()["hwdec-codecs"])
        } finally {
            PlaybackConfig.softwareForUnknown = emptySet()
        }
        assertEquals("h264,hevc,vp9,av1", PlaybackConfig().getOptionTable()["hwdec-codecs"])
    }

    @Test
    fun `quality mode decodes av1 in hardware too`() {
        val r = resolve(gen2, VideoFormat.AV1, mode = PlaybackMode.QUALITY)
        assertEquals(Triple(DecodeMode.MEDIACODEC_COPY, Renderer.VULKAN, "gpu-next"), r.setup())
    }

    @Test
    fun `a stuttering setup is replaced and the best one stays when all stutter`() {
        val order = mutableListOf<String>()
        val rates = listOf(300L, 100L, 200L, 220L, 250L)
        for (drops in rates) {
            val key = resolve(gen2, VideoFormat.H264_8BIT).tuning!!
            order += key.candidate
            PlaybackTuning.record(key.case, key.candidate, 500, drops / 3)
            assertEquals("not judged on a few seconds", key, resolve(gen2, VideoFormat.H264_8BIT).tuning)
            PlaybackTuning.record(key.case, key.candidate, 1_000, drops)
        }
        assertEquals(listOf("mediacodec+gles+gpu", "mediacodec-copy+gles+gpu", "mediacodec,mediacodec-copy+vulkan+gpu-next", "mediacodec-copy+vulkan+gpu-next", "no+vulkan+gpu"), order)
        assertEquals(order[1], resolve(gen2, VideoFormat.H264_8BIT).tuning!!.candidate)
        // Another size is another case.
        assertEquals(order[0], resolve(gen2, VideoFormat.H264_8BIT, ClipInfo(VideoFormat.H264_8BIT, 24.0, 1280, 720)).tuning!!.candidate)
    }

    @Test
    fun `a smooth setup stays and a failed one is left at once`() {
        val key = resolve(dimensity, VideoFormat.VP9).tuning!!
        PlaybackTuning.record(key.case, key.candidate, 5_000, 10)
        assertEquals(key, resolve(dimensity, VideoFormat.VP9).tuning)
        PlaybackTuning.recordFailure(key.case, key.candidate)
        assertEquals("mediacodec-copy+gles+gpu", resolve(dimensity, VideoFormat.VP9).tuning!!.candidate)
        val large = resolve(dimensity, VideoFormat.HEVC, uhd).tuning!!
        PlaybackTuning.recordFailure(large.case, large.candidate)
        val second = resolve(dimensity, VideoFormat.HEVC, uhd)
        assertEquals("straight to Vulkan", DecodeMode.MEDIACODEC_VULKAN to Renderer.VULKAN, second.decodeMode to second.renderer)
        PlaybackTuning.recordFailure(second.tuning!!.case, second.tuning.candidate)
        assertEquals("4K never goes to copy-back", DecodeMode.SOFTWARE, resolve(dimensity, VideoFormat.HEVC, uhd).decodeMode)
    }

    @Test
    fun `windows that say nothing are left out`() {
        fun w(elapsed: Long = 10_000, moved: Long = 10_000, before: Long = 5, now: Long = 8, fps: Double = 24.0, speed: Double = 1.0) =
            PlaybackTuning.window(elapsed, moved, before, now, fps, speed, 120.0)
        assertEquals(240L to 3L, w())
        assertNull("seek", w(moved = 95_000))
        assertNull("buffering", w(moved = 4_000))
        assertNull("new handle", w(now = 0))
        assertNull("speed", w(speed = 1.5))
        assertNull("unknown rate", w(fps = 0.0))
        assertNull("more frames than the screen shows", w(fps = 240.0))
    }

    @Test
    fun `gpu families`() {
        assertEquals(GpuFamily.ADRENO, GpuFamily.of("Adreno (TM) 642L"))
        assertEquals(GpuFamily.ADRENO_OLD, GpuFamily.of("Adreno (TM) 540"))
        assertEquals(GpuFamily.ADRENO, GpuFamily.of("ANGLE (Qualcomm, Vulkan 1.3.128 (Adreno (TM) 740 (0x43050A01)), Qualcomm Driver)"))
        assertEquals(GpuFamily.MALI, GpuFamily.of("Immortalis-G715 MC11"))
        assertEquals(GpuFamily.XCLIPSE, GpuFamily.of("ANGLE (Samsung Xclipse 940) on Vulkan 1.3.264"))
        assertEquals(GpuFamily.POWERVR, GpuFamily.of("PowerVR Rogue GE8320"))
        assertEquals(GpuFamily.OTHER, GpuFamily.of(null))
    }

    @Test
    fun `profile and measurements survive storage`() {
        assertEquals(gen2, DeviceProfile.decode(gen2.encode()))
        assertNull(DeviceProfile.decode("soc=x"))
        assertNull(DeviceProfile.decode(gen2.encode().replace("8192", "many")))
        assertEquals("Vulkan 1.3", gen2.vulkanText)
        val samples = mapOf("av1/fhd/30/8|no+gles+gpu" to TuningSample(2_000, 40), "av1/uhd/30/8|${PlaybackTuning.candidateId(resolve(dimensity, VideoFormat.HEVC, uhd).profile.copy(decodeMode = DecodeMode.MEDIACODEC_VULKAN))}" to TuningSample(failed = true))
        assertEquals(samples, PlaybackTuning.decode(PlaybackTuning.encode(samples)))
        assertTrue(PlaybackTuning.decode("junk\n=1\na=b").isEmpty())
        assertFalse(TuningSample(29_000, 29_000).plus(2_000, 0).frames > TuningSample.FADE_FRAMES)
    }

    @Test
    fun `copied hardware can be chosen where the direct way shows a broken picture`() {
        val copied = resolve(dimensity, VideoFormat.HEVC, decoder = DecoderChoice.COPY)
        assertEquals(Triple(DecodeMode.MEDIACODEC_COPY, Renderer.GLES, "gpu"), copied.setup())
        assertEquals(DecoderChoice.COPY, copied.decoder)
        assertNull(copied.tuning)
        // 4K cannot be copied fast enough, and without a hardware decoder there is nothing to copy.
        assertEquals(direct, resolve(gen2, VideoFormat.HEVC, uhd, DecoderChoice.COPY).setup())
        assertEquals(DecodeMode.SOFTWARE, resolve(sd845, VideoFormat.AV1, decoder = DecoderChoice.COPY).decodeMode)
    }

    @Test
    fun `dolby vision 5 is decoded in software and drawn by gpu-next`() {
        val clip = uhd.copy(dolbyVision = 5)
        for (device in listOf(redwood, gen2)) for (mode in PlaybackMode.entries) for (choice in DecoderChoice.entries) {
            assertEquals(Triple(DecodeMode.SOFTWARE, Renderer.VULKAN, "gpu-next"), resolve(device, VideoFormat.HEVC, clip, choice, mode).setup())
        }
        val gles = Triple(DecodeMode.SOFTWARE, Renderer.GLES, "gpu-next")
        assertEquals(gles, resolve(gen2, VideoFormat.HEVC, clip, vulkan = false).setup())
        assertEquals(gles, resolve(gen2, VideoFormat.HEVC, clip, renderer = RendererSetting.GLES).setup())
        // Profile 8 has an HDR10 picture underneath: like any HEVC.
        assertEquals(direct, resolve(gen2, VideoFormat.HEVC, uhd.copy(dolbyVision = 8)).setup())
    }

    @Test
    fun `10-bit counts when any hardware decoder of the format has it`() {
        val large = HwDecoder(tenBit = false, maxWidth = 7680, maxHeight = 4320)
        val deep = HwDecoder(tenBit = true, maxWidth = 3840, maxHeight = 2160)
        assertEquals(large.copy(tenBit = true), listOf(large, deep).together())
        assertEquals(large, listOf(large).together())
        assertEquals(null, emptyList<HwDecoder>().together())
    }

    @Test
    fun `software comes after a hardware decoder that stutters every way`() {
        val cheap = DeviceProfile("MT6769", "Mali-G52 MC2", (1 shl 22) or (1 shl 12), threeCodecs)
        for ((vulkan, hardwareWays) in listOf(true to 4, false to 2)) {
            PlaybackTuning.install(cheap, emptyMap())
            val tried = List(hardwareWays + 1) {
                val r = resolve(cheap, VideoFormat.HEVC, vulkan = vulkan)
                PlaybackTuning.recordFailure(r.tuning!!.case, r.tuning.candidate)
                r.decodeMode
            }
            assertEquals(direct.first, tried.first())
            assertEquals(hardwareWays, tried.indexOf(DecodeMode.SOFTWARE))
        }
    }
}
