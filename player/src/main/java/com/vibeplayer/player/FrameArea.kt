package com.vibeplayer.player

/** The part of the surface the video covers. */
data class FrameArea(val left: Int, val top: Int, val width: Int, val height: Int) {
    companion object {
        /** From mpv's osd-dimensions: the surface and the margins around the video, negative when it is zoomed beyond the edge. */
        fun of(w: Int, h: Int, left: Int, top: Int, right: Int, bottom: Int): FrameArea? {
            val l = left.coerceAtLeast(0)
            val t = top.coerceAtLeast(0)
            val width = w - l - right.coerceAtLeast(0)
            val height = h - t - bottom.coerceAtLeast(0)
            return if (width > 0 && height > 0) FrameArea(l, t, width, height) else null
        }
    }
}
