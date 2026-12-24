package com.vibeplayer.player

import kotlin.math.pow
import kotlin.math.roundToInt

/** What the app does itself while the decoder draws straight on the screen ([DecoderChoice.DIRECT]). */
object DirectOutput {
    private val PICTURE_SUBTITLES = setOf("hdmv_pgs_subtitle", "dvd_subtitle", "dvb_subtitle", "xsub", "arib_caption")

    /** Why this video needs the graphics chip, in words for the user; null when it does not. [hwdec]: null before the first picture. */
    fun problem(
        rotate: Int = 0, subtitleCodecs: List<String?> = emptyList(), deinterlace: Boolean = false, pictureAdjusted: Boolean = false, shaders: Boolean = false, hwdec: String? = null
    ): String? = when {
        rotate % 360 != 0 -> "This video is turned by the graphics chip"
        subtitleCodecs.any { it in PICTURE_SUBTITLES } -> "These subtitles are pictures: drawn by the graphics chip"
        deinterlace -> "Deinterlacing uses the graphics chip"
        pictureAdjusted -> "The picture settings use the graphics chip"
        shaders -> "The shader uses the graphics chip"
        hwdec != null && hwdec != DecodeMode.MEDIACODEC_ZERO_COPY.hwdec -> "The hardware cannot decode this video"
        else -> null
    }

    /** Left, top, width and height of the picture on a screen of [boxWidth] x [boxHeight], enlarged as [zoom] says. */
    fun place(aspect: String?, videoWidth: Int, videoHeight: Int, boxWidth: Int, boxHeight: Int, zoom: ZoomArea): List<Int> {
        val (w, h) = size(aspect, videoWidth, videoHeight, boxWidth, boxHeight)
        val width = w * 2.0.pow(zoom.zoom)
        val height = h * 2.0.pow(zoom.zoom)
        return listOf((boxWidth - width) / 2 + zoom.panX * width, (boxHeight - height) / 2 + zoom.panY * height, width, height).map { it.roundToInt() }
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
