package com.vibeplayer.player

import android.util.Log

/** How the picture and the subtitles look, kept for every file and every new mpv handle. */
internal class PictureControl(private val onMpv: ((Mpv) -> Unit) -> Unit) {
    @Volatile var adjust = PictureAdjust()
        private set

    /** Done by the GPU renderer: Quality mode only, the Efficient path has none that could. */
    @Volatile private var deband = false

    /** Goes to mpv with each file (loadfile's options), and at once when it changes. */
    @Volatile var subtitles = SubtitleStyle()
        private set

    /** A new mpv handle, on the command thread; mpv's own defaults are left alone. */
    fun applyTo(mpv: Mpv) {
        if (!adjust.isDefault) setAdjust(mpv)
        if (deband) mpv.set("deband", "yes")
    }

    private fun setAdjust(mpv: Mpv) = adjust.mpvProperties().forEach { (name, value) -> mpv.set(name, value) }

    fun setAdjust(wanted: PictureAdjust) {
        val a = wanted.normalized()
        if (a == adjust) return
        adjust = a
        onMpv {
            setAdjust(it)
            Log.i("VP", "setPictureAdjust $a")
        }
    }

    fun setDeband(on: Boolean) {
        if (on == deband) return
        deband = on
        onMpv { Log.i("VP", "setDeband $on res=${it.set("deband", if (on) "yes" else "no")}") }
    }

    private var drawn = false

    /** Draws a still picture again: the title of a terminal nobody sees is one of the options mpv does that for, if it changes. */
    fun drawAgain() = onMpv { mpv ->
        drawn = !drawn
        mpv.set("term-title", if (drawn) "1" else "2")
    }

    fun setSubtitles(style: SubtitleStyle) {
        val s = style.normalized()
        if (s == subtitles) return
        subtitles = s
        onMpv { mpv -> s.mpvOptions().forEach { (name, value) -> mpv.set(name, value) } }
    }
}
