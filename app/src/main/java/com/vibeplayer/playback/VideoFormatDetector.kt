package com.vibeplayer.playback

import android.annotation.SuppressLint
import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.SystemClock
import com.vibeplayer.player.ClipInfo
import com.vibeplayer.player.HdrOutputPolicy
import com.vibeplayer.player.Log
import com.vibeplayer.player.NetOptions
import com.vibeplayer.player.OperatingRate
import com.vibeplayer.player.VideoFormat

/**
 * Fast video format detection via Android MediaExtractor (MIME, profile, bit depth).
 *
 * Runs off the main thread in parallel with engine init / settings read, costing well under 50 ms.
 */
object VideoFormatDetector {

    /**
     * Pure function to determine [VideoFormat] from container/track metadata.
     * Accessible for host unit testing without Android runtime.
     */
    fun parseFormat(mime: String?, profile: Int? = null, bitDepth: Int? = null): VideoFormat {
        if (mime == null) return VideoFormat.OTHER
        val lowerMime = mime.lowercase().trim()

        if (lowerMime == DOLBY_VISION) return when (dolbyProfile(profile)) {
            9, 1, 0 -> VideoFormat.H264_8BIT
            10 -> VideoFormat.AV1
            else -> VideoFormat.HEVC
        }
        if (lowerMime.contains("av01") || lowerMime.contains("av1")) {
            return VideoFormat.AV1
        }
        if (lowerMime.contains("hevc") || lowerMime.contains("h265")) {
            return VideoFormat.HEVC
        }
        if (lowerMime.contains("vp9")) {
            return VideoFormat.VP9
        }
        if (lowerMime.contains("avc") || lowerMime.contains("h264")) {
            // Check if 10-bit (Hi10P)
            // AVCProfileHigh10 = 16, AVCProfileHigh422 = 32, AVCProfileHigh444 = 64
            val isHi10Profile = profile != null && (profile == 16 || profile == 32 || profile == 64)
            val is10BitDepth = bitDepth != null && bitDepth >= 10
            return if (isHi10Profile || is10BitDepth) {
                VideoFormat.H264_10BIT
            } else {
                VideoFormat.H264_8BIT
            }
        }

        return when (lowerMime) {
            "video/x-vnd.on2.vp8" -> VideoFormat.VP8
            "video/mpeg2" -> VideoFormat.MPEG2
            "video/mp4v-es" -> VideoFormat.MPEG4
            else -> VideoFormat.OTHER
        }
    }

    private const val DOLBY_VISION = "video/dolby-vision"

    /** Android numbers the Dolby Vision profiles as bits: 0x20 is profile 5 (DolbyVisionProfileDvheStn). Null when not stated. */
    fun dolbyProfile(profile: Int?): Int? =
        profile?.takeIf { it > 0 && it.countOneBits() == 1 }?.countTrailingZeroBits()

    /**
     * True when the track carries 10 or more bits per sample: an explicit bit depth, or a 10-bit
     * profile of HEVC (Main10, Main10 HDR10/HDR10+), VP9 (Profile 2/3) or AV1 (Main10 / HDR10 / HDR10+).
     * Pure, for host unit tests.
     */
    @SuppressLint("InlinedApi") // plain numbers, compiled in
    fun isTenBit(mime: String?, profile: Int?, bitDepth: Int?): Boolean {
        if (bitDepth != null && bitDepth >= 10) return true
        if (profile == null || mime == null) return false
        val m = mime.lowercase()
        return when {
            m == DOLBY_VISION -> parseFormat(m, profile) != VideoFormat.H264_8BIT
            m.contains("hevc") || m.contains("h265") -> profile in setOf(
                MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10,
                MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10,
                MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus
            )
            m.contains("vp9") -> profile in setOf(
                MediaCodecInfo.CodecProfileLevel.VP9Profile2, MediaCodecInfo.CodecProfileLevel.VP9Profile3,
                MediaCodecInfo.CodecProfileLevel.VP9Profile2HDR, MediaCodecInfo.CodecProfileLevel.VP9Profile3HDR,
                MediaCodecInfo.CodecProfileLevel.VP9Profile2HDR10Plus, MediaCodecInfo.CodecProfileLevel.VP9Profile3HDR10Plus
            )
            m.contains("av01") || m.contains("av1") -> profile in setOf(
                MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10,
                MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10HDR10,
                MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10HDR10Plus
            )
            else -> false
        }
    }

    /** Stored as a whole number or a float; before Android 10 there is no call that takes both. */
    private fun frameRate(format: MediaFormat): Double? =
        try { format.getInteger(MediaFormat.KEY_FRAME_RATE).toDouble() } catch (_: ClassCastException) {
            try { format.getFloat(MediaFormat.KEY_FRAME_RATE).toDouble() } catch (_: ClassCastException) { null }
        }

    /**
     * Detects [VideoFormat] for the given file or content URI using [MediaExtractor].
     * Must be called off the main thread.
     */
    fun detect(context: Context, pathOrUri: String, identityKey: String? = null): VideoFormat =
        detectClip(context, pathOrUri, identityKey).format

    private class Look(val key: String, val clip: ClipInfo, val atMs: Long)
    @Volatile private var lastLook: Look? = null

    /** The player screen looks at the file first and the service, which opens it, right after. */
    private const val REMEMBERED_MS = 5_000L

    /**
     * [detect] plus the track's frame rate (KEY_FRAME_RATE, null when absent or implausible), size and
     * bit depth, for the MediaCodec operating-rate hint (P6-08 fix). Must be called off the main thread.
     */
    fun detectClip(context: Context, pathOrUri: String, identityKey: String? = null): ClipInfo {
        // P13: never probe over the network. MediaExtractor on a stream URL blocks for up to ~30 s
        // (NuCachedSource2 retries) before the player may open it, and a provider file would connect to its
        // server once more; mpv finds the format itself and the default configuration row applies.
        if (NetOptions.isUrl(pathOrUri) || identityKey?.let { NetOptions.isUrl(it) } == true ||
            identityKey?.startsWith("content://${context.packageName}.netfiles/") == true
        ) {
            Log.i("VP-Perf", "Format detection skipped for a network file")
            return ClipInfo(VideoFormat.OTHER)
        }
        val startMs = SystemClock.elapsedRealtime()
        val key = identityKey ?: pathOrUri
        lastLook?.let { if (it.key == key && startMs - it.atMs < REMEMBERED_MS) return it.clip }
        val extractor = MediaExtractor()
        try {
            val targetUriString = when {
                identityKey?.startsWith("content://") == true -> identityKey
                pathOrUri.startsWith("content://") -> pathOrUri
                else -> null
            }

            if (targetUriString != null) {
                extractor.setDataSource(context, Uri.parse(targetUriString), null)
            } else {
                val cleanPath = if (pathOrUri.startsWith("file://")) {
                    pathOrUri.removePrefix("file://")
                } else {
                    pathOrUri
                }
                extractor.setDataSource(cleanPath)
            }

            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/")) {
                    val profile = if (format.containsKey(MediaFormat.KEY_PROFILE)) {
                        try { format.getInteger(MediaFormat.KEY_PROFILE) } catch (_: Throwable) { null }
                    } else null

                    val bitDepth = when {
                        format.containsKey("bit-depth") -> try { format.getInteger("bit-depth") } catch (_: Throwable) { null }
                        format.containsKey("bits-per-sample") -> try { format.getInteger("bits-per-sample") } catch (_: Throwable) { null }
                        else -> null
                    }

                    val detected = parseFormat(mime, profile, bitDepth)
                    val fps = if (format.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                        frameRate(format)
                    } else null
                    val width = intOrNull(format, MediaFormat.KEY_WIDTH)
                    val height = intOrNull(format, MediaFormat.KEY_HEIGHT)
                    val clip = ClipInfo(
                        format = detected,
                        fps = OperatingRate.sanitizeFps(fps),
                        width = width,
                        height = height,
                        tenBit = isTenBit(mime, profile, bitDepth),
                        hdrTransfer = HdrOutputPolicy.transferFromMediaFormat(intOrNull(format, MediaFormat.KEY_COLOR_TRANSFER)),
                        dolbyVision = if (mime.lowercase() == DOLBY_VISION) dolbyProfile(profile) else null,
                        rotation = intOrNull(format, MediaFormat.KEY_ROTATION) ?: 0
                    )
                    val costMs = SystemClock.elapsedRealtime() - startMs
                    Log.i("VP-Perf", "Format detection for $pathOrUri took ${costMs} ms: mime=$mime profile=$profile bitDepth=$bitDepth hdr=${clip.hdrTransfer} fps=$fps ${width}x$height -> $detected")
                    lastLook = Look(key, clip, SystemClock.elapsedRealtime())
                    return clip
                }
            }
        } catch (e: Throwable) {
            Log.w("VP", "Format detection failed for $pathOrUri (${e.message}), falling back to OTHER")
        } finally {
            try {
                extractor.release()
            } catch (_: Throwable) {}
        }
        val costMs = SystemClock.elapsedRealtime() - startMs
        Log.i("VP-Perf", "Format detection for $pathOrUri took ${costMs} ms -> OTHER (fallback)")
        return ClipInfo(VideoFormat.OTHER)
    }

    private fun intOrNull(format: MediaFormat, key: String): Int? =
        if (format.containsKey(key)) try { format.getInteger(key) } catch (_: Throwable) { null } else null
}
