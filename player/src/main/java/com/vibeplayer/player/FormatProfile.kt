package com.vibeplayer.player

/**
 * Recognized video formats for per-format configuration selection.
 */
enum class VideoFormat(val label: String, val formatKey: String) {
    H264_8BIT("H.264 8-bit", "h264_8bit"),
    H264_10BIT("H.264 10-bit (Hi10P)", "h264_10bit"),
    HEVC("HEVC 8/10-bit", "hevc"),
    VP9("VP9", "vp9"),
    AV1("AV1 (any)", "av1"),
    VP8("VP8", "vp8"),
    MPEG2("MPEG-2", "mpeg2"),
    MPEG4("MPEG-4 (DivX, Xvid)", "mpeg4"),
    OTHER("other", "other")
}

/**
 * Decoding modes for video decoding in mpv.
 */
enum class DecodeMode(val hwdec: String) {
    MEDIACODEC_COPY("mediacodec-copy"),
    /** On OpenGL ES. */
    MEDIACODEC_ZERO_COPY("mediacodec"),
    /** The same on Vulkan (native/patches/mpv); copies where the driver cannot take the decoder's frames. */
    MEDIACODEC_VULKAN("mediacodec,mediacodec-copy"),
    SOFTWARE("no");

    companion object {
        fun fromHwdec(value: String): DecodeMode? = entries.firstOrNull { it.hwdec == value }
    }
}

/**
 * User-selected renderer setting.
 */
enum class RendererSetting {
    AUTO,
    VULKAN,
    GLES
}

/**
 * A per-format profile entry defining the measured best configuration on this phone.
 */
data class FormatProfile(
    val format: VideoFormat,
    val decodeMode: DecodeMode,
    val preferredRenderer: Renderer,
    val vo: String,
    val reason: String,
    /** Used instead of [decodeMode]/[vo]/[reason] when the row prefers Vulkan but runs on OpenGL ES. */
    val glesDecodeMode: DecodeMode? = null,
    val glesVo: String? = null,
    val glesReason: String? = null,
    /** MediaCodec clock hint policy (format_table.json "operatingRate", see [OperatingRate]). */
    val operatingRate: OperatingRatePolicy = OperatingRatePolicy.AUTO,
    /** Software decoding that leaves out the loop filter on frames no other frame is built from: less work, slightly blockier. */
    val light: Boolean = false
)

/** The case and the candidate that dropped frames are counted for. */
data class TuningKey(val case: String, val candidate: String)

/**
 * The final configuration picked before opening the video.
 */
data class ResolvedConfiguration(
    val format: VideoFormat,
    val profile: FormatProfile,
    val decodeMode: DecodeMode,
    val renderer: Renderer,
    val vo: String,
    val reason: String,
    val isQualityMode: Boolean = false,
    /** Which table the row came from: a driver hash, "default" or "built-in". */
    val tableSource: String = "",
    /** What the user chose for this format or file. */
    val decoder: DecoderChoice = DecoderChoice.AUTO,
    /** Set while this phone still measures which configuration is smoothest ([PlaybackTuning]). */
    val tuning: TuningKey? = null,
    /** No other decoder shows this video correctly ([ClipInfo.needsDolbyReshaping]). */
    val needsSoftware: Boolean = false
) {
    val chosenRowDescription: String
        get() = "${format.label} -> ${decodeMode.hwdec} / $renderer ($vo)" +
            if (tableSource.isNotEmpty()) " [table ${tableSource.take(8)}]" else ""
}

