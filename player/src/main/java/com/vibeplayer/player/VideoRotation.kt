package com.vibeplayer.player

/** The size a video is shown at, after its container rotation (mpv `video-out-params/rotate`, degrees). */
object VideoRotation {
    fun displaySize(width: Int, height: Int, rotate: Int): Pair<Int, Int> =
        if (Math.floorMod(rotate, 180) == 90) height to width else width to height

    /**
     * What mpv shows now; null while it shows no video. dwidth and dheight are the frame before mpv turns it: a
     * phone clip filmed upright is usually stored landscape with rotate=90.
     */
    internal fun shownSize(mpv: Mpv): Pair<Int, Int>? {
        val width = mpv.long("dwidth")?.toInt() ?: return null
        val height = mpv.long("dheight")?.toInt() ?: return null
        // The empty window mpv opens before the first frame, also in the middle of a video when the screen is new.
        if (width == 960 && height == 540 && mpv.string("video-out-params/pixelformat") == "rgba" &&
            mpv.string("video-params/pixelformat") != "rgba"
        ) return null
        return displaySize(width, height, mpv.long("video-out-params/rotate")?.toInt() ?: 0)
    }
}
