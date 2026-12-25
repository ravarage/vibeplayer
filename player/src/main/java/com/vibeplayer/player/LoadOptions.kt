package com.vibeplayer.player

/** What `loadfile` is told about one file, so that the next one starts clean. */
internal object LoadOptions {
    /**
     * A-B repeat, loop, subtitle style and pause are global in mpv: written on every load, so that a new file starts without
     * the last one's and a reload of the same file (reconfigure, fallback) keeps its own.
     */
    fun of(request: LoadRequest, withoutVideo: Boolean, state: PlayerState, subtitles: SubtitleStyle, paused: Boolean): List<String> = buildList {
        if (withoutVideo) add("vid=no")
        addAll(request.startOptions())
        val (from, to) = AbLoop.mpvValues(state.abLoopAMs, state.abLoopBMs)
        add("ab-loop-a=$from")
        add("ab-loop-b=$to")
        add("loop-file=" + AbLoop.wholeFile(state.loopFile))
        subtitles.mpvOptions().forEach { (name, value) -> add("$name=$value") }
        // Chosen again by language once the new file's tracks are known (TrackControl).
        add("secondary-sid=no")
        if (paused) add("pause=yes")
        AspectOptions.of(request.aspect).forEach { (name, value) -> add("$name=$value") }
    }

    /** Sign-in headers stay out of the log (P13). */
    fun forLog(options: List<String>): String =
        options.joinToString(",") { if (it.startsWith(HEADERS)) "$HEADERS<hidden>" else it }

    private const val HEADERS = "http-header-fields="
}
