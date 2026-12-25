package com.vibeplayer.player

import java.util.Locale

/** Going to another place in the file. tools/devcheck reads the log lines. */
internal class SeekControl(private val onMpv: ((Mpv) -> Unit) -> Unit, private val now: () -> Long, private val onAsked: () -> Unit) {
    @Volatile private var keyframeSeekAt = Long.MIN_VALUE / 2

    /** Not [exact] while a finger moves: to the key frame before, and not more often than mpv can show. */
    fun to(positionMs: Long, exact: Boolean) {
        onAsked()
        if (!exact) {
            val time = now()
            if (time - keyframeSeekAt < KEYFRAME_STEP_MS) return
            keyframeSeekAt = time
        }
        onMpv { mpv ->
            val flag = if (exact) "exact" else "keyframes"
            mpv.command("seek", (positionMs / 1000.0).toString(), "absolute+$flag")
            Log.i("VP", "seekTo $positionMs ms ($flag)")
        }
    }

    fun by(seconds: Double, exact: Boolean) {
        onAsked()
        onMpv { mpv ->
            val sec = String.format(Locale.US, "%.3f", seconds)
            val flag = if (exact) "relative+exact" else "relative"
            mpv.command("seek", sec, flag)
            Log.i("VP", "seekRelative $sec s ($flag)")
        }
    }

    /** One frame forward or back while paused. */
    fun frame(forward: Boolean) = onMpv { mpv ->
        val res = mpv.command(if (forward) "frame-step" else "frame-back-step")
        Log.i("VP", "frame step forward=$forward res=$res")
    }

    /** To the start of the previous or next subtitle line (text subtitles mpv has read). */
    fun subtitleLine(next: Boolean) = onMpv { mpv ->
        val res = mpv.command("sub-seek", if (next) "1" else "-1")
        Log.i("VP", "sub-seek next=$next res=$res")
    }

    private companion object {
        const val KEYFRAME_STEP_MS = 50L
    }
}

/** Seconds the way mpv's seek takes them. */
internal fun Mpv.seekExactly(seconds: Double) = command("seek", String.format(Locale.US, "%.3f", seconds), "absolute+exact")

/**
 * Where to seek to after the picture was switched on again, null when it finds its place by itself. [silent]: it would start at the
 * key frame before, with no sound to lead it back. Paused: mpv keeps a first frame that lies after the sound until the sound gets
 * there, and the picture would stay black.
 */
internal fun Mpv.placeOfNewPicture(silent: Boolean): Double? = if (silent || flag("pause") == true) double("time-pos") else null

/** Null while nothing plays. */
internal fun Mpv.positionMs(): Long? = double("time-pos")?.takeIf { !it.isNaN() }?.let { (it * 1000.0).toLong() }
