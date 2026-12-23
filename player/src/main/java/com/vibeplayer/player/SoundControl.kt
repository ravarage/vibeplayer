package com.vibeplayer.player

import android.util.Log

/** Loudness and sound filters, kept for every file and every new mpv handle. tools/devcheck reads the log lines. */
internal class SoundControl(private val onMpv: ((Mpv) -> Unit) -> Unit) {
    @Volatile var nightMode = false
        private set

    @Volatile var equalizer = Equalizer()
        private set

    /** mpv's volume in percent: 100, or more while it is boosted above the media maximum. */
    @Volatile var boost = VolumeBoost.NONE.toDouble()
        private set

    /** Quieter for a moment, because another app plays a short sound. */
    @Volatile private var ducked = false

    private val volume get() = if (ducked) boost * DUCKED else boost

    /** A new mpv handle, on the command thread. */
    fun applyTo(mpv: Mpv) {
        mpv.set("volume", volume)
        if (nightMode || equalizer.isActive) setFilters(mpv)
    }

    private fun setFilters(mpv: Mpv) = mpv.set("af", AudioFilters.chain(nightMode, equalizer))

    fun setNightMode(on: Boolean) {
        if (on == nightMode) return
        nightMode = on
        onMpv { Log.i("VP", "setNightMode $on res=${setFilters(it)}") }
    }

    fun setEqualizer(wanted: Equalizer) {
        val e = wanted.normalized()
        if (e == equalizer) return
        equalizer = e
        onMpv { Log.i("VP", "setEqualizer enabled=${e.enabled} gains=${e.gains} res=${setFilters(it)}") }
    }

    fun setBoost(percent: Double) {
        val v = percent.coerceIn(VolumeBoost.NONE.toDouble(), VolumeBoost.MPV_VOLUME_MAX.toDouble())
        if (v == boost) return
        boost = v
        onMpv {
            it.set("volume", volume)
            Log.i("VP", "setBoostVolume $v (ducked=$ducked)")
        }
    }

    fun duck(on: Boolean) {
        if (on == ducked) return
        ducked = on
        onMpv {
            it.set("volume", volume)
            Log.i("VP", if (on) "PlayerEngine ducking audio: volume $boost -> $volume" else "PlayerEngine unducking audio: volume restored to $volume")
        }
    }

    private companion object {
        const val DUCKED = 0.3
    }
}
