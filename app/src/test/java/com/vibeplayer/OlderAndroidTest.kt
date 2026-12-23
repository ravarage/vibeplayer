package com.vibeplayer

import com.vibeplayer.data.subs.readUpTo
import com.vibeplayer.playback.DeviceProfiler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OlderAndroidTest {
    @Test
    fun `hardware decoders by name before android 10`() {
        for (n in listOf("OMX.qcom.video.decoder.avc", "OMX.MTK.VIDEO.DECODER.HEVC", "OMX.Exynos.avc.dec", "OMX.hisi.video.decoder.avc", "c2.qti.vp9.decoder"))
            assertTrue(n, DeviceProfiler.looksLikeHardware(n))
        for (n in listOf("OMX.google.h264.decoder", "c2.android.av1.decoder", "OMX.SEC.avc.sw.dec", "OMX.ffmpeg.h264.decoder", "OMX.qcom.video.decoder.hevcswvdec"))
            assertFalse(n, DeviceProfiler.looksLikeHardware(n))
    }

    @Test
    fun `reading stops at the limit and at the end`() {
        val data = ByteArray(50_000) { it.toByte() }
        assertTrue(data.copyOf(20_001).contentEquals(data.inputStream().readUpTo(20_001)))
        assertEquals(50_000, data.inputStream().readUpTo(60_000).size)
        assertEquals(0, ByteArray(0).inputStream().readUpTo(5).size)
    }
}
