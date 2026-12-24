package com.vibeplayer.playback

import com.vibeplayer.player.VideoFormat
import org.junit.Assert.assertEquals
import org.junit.Test

class VideoFormatDetectorTest {

    @Test
    fun `parseFormat detects h264 8-bit correctly`() {
        assertEquals(VideoFormat.H264_8BIT, VideoFormatDetector.parseFormat("video/avc"))
        assertEquals(VideoFormat.H264_8BIT, VideoFormatDetector.parseFormat("video/avc", profile = 1, bitDepth = 8))
        assertEquals(VideoFormat.H264_8BIT, VideoFormatDetector.parseFormat("video/avc", profile = 2, bitDepth = 8))
        assertEquals(VideoFormat.H264_8BIT, VideoFormatDetector.parseFormat("video/avc", profile = 8, bitDepth = 8)) // High profile 8-bit
        assertEquals(VideoFormat.H264_8BIT, VideoFormatDetector.parseFormat("video/h264"))
    }

    @Test
    fun `parseFormat detects h264 10-bit Hi10P correctly`() {
        // High 10 profile = 16, High 4:2:2 = 32, High 4:4:4 = 64
        assertEquals(VideoFormat.H264_10BIT, VideoFormatDetector.parseFormat("video/avc", profile = 16))
        assertEquals(VideoFormat.H264_10BIT, VideoFormatDetector.parseFormat("video/avc", profile = 32))
        assertEquals(VideoFormat.H264_10BIT, VideoFormatDetector.parseFormat("video/avc", profile = 64))
        assertEquals(VideoFormat.H264_10BIT, VideoFormatDetector.parseFormat("video/avc", bitDepth = 10))
        assertEquals(VideoFormat.H264_10BIT, VideoFormatDetector.parseFormat("video/h264", bitDepth = 10))
    }

    @Test
    fun `parseFormat detects hevc correctly`() {
        assertEquals(VideoFormat.HEVC, VideoFormatDetector.parseFormat("video/hevc"))
        assertEquals(VideoFormat.HEVC, VideoFormatDetector.parseFormat("video/hevc", profile = 1, bitDepth = 8))
        assertEquals(VideoFormat.HEVC, VideoFormatDetector.parseFormat("video/hevc", profile = 2, bitDepth = 10))
        assertEquals(VideoFormat.HEVC, VideoFormatDetector.parseFormat("video/h265"))
    }

    @Test
    fun `parseFormat detects vp9 correctly`() {
        assertEquals(VideoFormat.VP9, VideoFormatDetector.parseFormat("video/x-vnd.on2.vp9"))
        assertEquals(VideoFormat.VP9, VideoFormatDetector.parseFormat("video/vp9"))
    }

    @Test
    fun `parseFormat detects av1 correctly`() {
        assertEquals(VideoFormat.AV1, VideoFormatDetector.parseFormat("video/av01"))
        assertEquals(VideoFormat.AV1, VideoFormatDetector.parseFormat("video/av1"))
        assertEquals(VideoFormat.AV1, VideoFormatDetector.parseFormat("video/av01", bitDepth = 10))
    }

    @Test
    fun `parseFormat falls back to other for unknown formats and audio`() {
        assertEquals(VideoFormat.MPEG4, VideoFormatDetector.parseFormat("video/mp4v-es"))
        assertEquals(VideoFormat.MPEG2, VideoFormatDetector.parseFormat("video/mpeg2"))
        assertEquals(VideoFormat.VP8, VideoFormatDetector.parseFormat("video/x-vnd.on2.vp8"))
        assertEquals(VideoFormat.OTHER, VideoFormatDetector.parseFormat("video/mpeg"))
        assertEquals(VideoFormat.OTHER, VideoFormatDetector.parseFormat("audio/mp4a-latm"))
        assertEquals(VideoFormat.OTHER, VideoFormatDetector.parseFormat(null))
        assertEquals(VideoFormat.OTHER, VideoFormatDetector.parseFormat(""))
    }

    @Test
    fun tenBitFromProfileOrBitDepth() {
        val main10 = android.media.MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10
        val main = android.media.MediaCodecInfo.CodecProfileLevel.HEVCProfileMain
        org.junit.Assert.assertTrue(VideoFormatDetector.isTenBit("video/hevc", main10, null))
        org.junit.Assert.assertTrue(VideoFormatDetector.isTenBit("video/hevc", main, 10))
        org.junit.Assert.assertFalse(VideoFormatDetector.isTenBit("video/hevc", main, null))
        org.junit.Assert.assertFalse(VideoFormatDetector.isTenBit("video/hevc", null, null))
        org.junit.Assert.assertTrue(VideoFormatDetector.isTenBit("video/x-vnd.on2.vp9",
            android.media.MediaCodecInfo.CodecProfileLevel.VP9Profile2, null))
        org.junit.Assert.assertFalse(VideoFormatDetector.isTenBit("video/x-vnd.on2.vp9",
            android.media.MediaCodecInfo.CodecProfileLevel.VP9Profile0, null))
        org.junit.Assert.assertTrue(VideoFormatDetector.isTenBit("video/av01",
            android.media.MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10, null))
        // H.264 10-bit is its own format (parseFormat); an H.264 profile number alone is not read here.
        org.junit.Assert.assertFalse(VideoFormatDetector.isTenBit("video/avc", main10, null))
    }

    @Test
    fun `dolby vision goes by the codec underneath`() {
        val dv = "video/dolby-vision"
        assertEquals(5, VideoFormatDetector.dolbyProfile(0x20))
        assertEquals(8, VideoFormatDetector.dolbyProfile(0x100))
        assertEquals(null, VideoFormatDetector.dolbyProfile(0))
        assertEquals(null, VideoFormatDetector.dolbyProfile(null))
        assertEquals(VideoFormat.HEVC, VideoFormatDetector.parseFormat(dv, 0x20))
        assertEquals(VideoFormat.HEVC, VideoFormatDetector.parseFormat(dv))
        assertEquals(VideoFormat.H264_8BIT, VideoFormatDetector.parseFormat(dv, 0x200))
        assertEquals(VideoFormat.AV1, VideoFormatDetector.parseFormat(dv, 0x400))
        assertEquals(true, VideoFormatDetector.isTenBit(dv, 0x100, null))
        assertEquals(false, VideoFormatDetector.isTenBit(dv, 0x200, null))
    }
}
