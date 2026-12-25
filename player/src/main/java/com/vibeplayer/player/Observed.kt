package com.vibeplayer.player

/** The mpv properties the engine is told about when they change, in the order they are asked for. */
internal enum class Observed(val property: String, val format: Int, private val directOnly: Boolean = false) {
    PAUSE("pause", MpvFormat.FLAG),
    DURATION("duration", MpvFormat.DOUBLE),
    TIME_POS("time-pos", MpvFormat.DOUBLE),
    HWDEC("hwdec-current", MpvFormat.STRING),
    EOF("eof-reached", MpvFormat.FLAG),
    BUFFERING("paused-for-cache", MpvFormat.FLAG),
    SPEED("speed", MpvFormat.DOUBLE),
    WIDTH("dwidth", MpvFormat.INT64),
    HEIGHT("dheight", MpvFormat.INT64),
    /** video-out-params, like dwidth/dheight: the rotation the VO still applies (0 when a filter already did). */
    ROTATE("video-out-params/rotate", MpvFormat.INT64),
    VIDEO_CODEC("video-codec", MpvFormat.STRING),
    VIDEO_FORMAT("video-format", MpvFormat.STRING),
    AUDIO_TRACK("aid", MpvFormat.STRING),
    SUBTITLE_TRACK("sid", MpvFormat.STRING),
    CONTAINER_FPS("container-fps", MpvFormat.DOUBLE),
    HDR_GAMMA("video-params/gamma", MpvFormat.STRING),
    /** The app draws the subtitles while the decoder draws the picture. */
    SUBTITLE_TEXT("sub-text", MpvFormat.STRING, directOnly = true),
    SECOND_SUBTITLE_TEXT("secondary-sub-text", MpvFormat.STRING, directOnly = true),
    CHAPTER("chapter", MpvFormat.INT64),
    CHAPTER_COUNT("chapter-list/count", MpvFormat.INT64),
    TRACK_COUNT("track-list/count", MpvFormat.INT64);

    /** The number mpv knows the observation by. */
    private val reply get() = ordinal + 1L

    fun start(handle: Long) {
        MpvNative.observeProperty(handle, reply, property, format)
    }

    fun stop(handle: Long) {
        MpvNative.unobserveProperty(handle, reply)
    }

    companion object {
        fun wanted(direct: Boolean): List<Observed> = entries.filter { direct || !it.directOnly }
    }
}
