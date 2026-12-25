package com.vibeplayer.player

import java.util.Locale

/** One video as it is opened, and opened again on another mpv handle. */
data class LoadRequest(
    val path: String,
    val startPositionMs: Long = 0L,
    val audioTrackId: Int? = null,
    val audioEnabled: Boolean = true,
    val subTrackId: Int? = null,
    val subEnabled: Boolean = true,
    val speed: Double = 1.0,
    val aspect: String? = null,
    val subDelayMs: Int = 0,
    val audioDelayMs: Int = 0,
    /** Stable identity of the file (its content:// URI for an fdclose:// path). */
    val identity: String = path,
    /** What the format detection learned about the video track; null when unknown. */
    val clip: ClipInfo? = null,
    /** P13: per-file network options (cache, reconnect, sign-in headers). */
    val netOptions: List<String> = emptyList()
) {
    /**
     * The `loadfile` options that say where and how the file starts. mpv's speed and delays are global, so they are
     * always written: a file without its own would otherwise inherit those of the video before.
     */
    fun startOptions(): List<String> = buildList {
        if (startPositionMs > 0L) add("start=" + String.format(Locale.US, "%.3f", startPositionMs / 1000.0))
        track("aid", audioEnabled, audioTrackId)?.let(::add)
        track("sid", subEnabled, subTrackId)?.let(::add)
        add("speed=" + String.format(Locale.US, "%.2f", speed))
        add("sub-delay=${SyncDelay.toSeconds(subDelayMs)}")
        add("audio-delay=${SyncDelay.toSeconds(audioDelayMs)}")
    }

    /** Null: mpv chooses. */
    private fun track(option: String, enabled: Boolean, id: Int?): String? =
        if (!enabled) "$option=no" else id?.let { "$option=$it" }
}
