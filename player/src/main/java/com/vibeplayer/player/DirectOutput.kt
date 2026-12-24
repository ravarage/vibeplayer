package com.vibeplayer.player

import kotlin.math.roundToInt

/** What the app does itself while the decoder draws straight on the screen ([DecoderChoice.DIRECT]). */
object DirectOutput {
    private val PICTURE_SUBTITLES = setOf("hdmv_pgs_subtitle", "dvd_subtitle", "dvb_subtitle", "xsub", "arib_caption")

    /** Why this video needs the graphics chip, in words for the user; null when it does not. [hwdec]: null before the first picture. */
    fun problem(rotate: Int, subtitleCodec: String?, deinterlace: Boolean, hwdec: String?): String? = when {
        rotate % 360 != 0 -> "This video is turned by the graphics chip"
        subtitleCodec in PICTURE_SUBTITLES -> "These subtitles are pictures: drawn by the graphics chip"
        deinterlace -> "Deinterlacing uses the graphics chip"
        hwdec != null && hwdec != DecodeMode.MEDIACODEC_ZERO_COPY.hwdec -> "The hardware cannot decode this video"
        else -> null
    }

    /** Width and height of the picture on a screen of [boxWidth] x [boxHeight]; larger than the screen for "crop". */
    fun size(aspect: String?, videoWidth: Int, videoHeight: Int, boxWidth: Int, boxHeight: Int): Pair<Int, Int> {
        if (aspect == "stretch" || videoWidth <= 0 || videoHeight <= 0 || boxWidth <= 0 || boxHeight <= 0) return boxWidth to boxHeight
        val ratio = when (aspect) {
            "16:9" -> 16.0 / 9
            "4:3" -> 4.0 / 3
            else -> videoWidth.toDouble() / videoHeight
        }
        val widthLeads = boxWidth.toDouble() / boxHeight < ratio
        return if (widthLeads != (aspect == "crop")) boxWidth to (boxWidth / ratio).roundToInt() else (boxHeight * ratio).roundToInt() to boxHeight
    }
}
