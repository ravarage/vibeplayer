package com.vibeplayer.ui.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import com.vibeplayer.player.VolumeBoost
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Media volume plus the mpv boost as one level (0..[VolumeBoost.totalLevels]), for the swipe and the volume keys. */
internal class VolumeControl(
    private val audioManager: AudioManager,
    private val boost: () -> Double,
    private val setBoost: (Double) -> Unit,
    private val boostMax: () -> Int
) {
    val systemMax: Int by lazy { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }

    private val _level = MutableStateFlow(0)
    val level: StateFlow<Int> = _level.asStateFlow()

    /** A new value shows the volume on screen. */
    private val _changed = MutableStateFlow(0L)
    val changed: StateFlow<Long> = _changed.asStateFlow()

    private fun system(): Int = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
    private fun current(): Int = VolumeBoost.level(system(), boost(), systemMax, boostMax())

    /** Sets one level of the combined scale: the media volume, then mpv's volume above 100 %. */
    fun set(level: Int) {
        val l = level.coerceIn(0, VolumeBoost.totalLevels(systemMax, boostMax()))
        val split = VolumeBoost.split(l, systemMax, boostMax())
        if (system() != split.systemVolume) audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, split.systemVolume, 0)
        // Android may hold the media volume below its maximum (safe headphone volume): no boost then.
        val actual = system()
        val mpvVolume = if (actual < systemMax) VolumeBoost.NONE.toDouble() else split.mpvVolume
        setBoost(mpvVolume)
        _level.value = if (actual == split.systemVolume) l else VolumeBoost.level(actual, mpvVolume, systemMax, boostMax())
    }

    /** Volume keys. */
    fun step(steps: Int) {
        set(current() + steps)
        _changed.value = System.currentTimeMillis()
    }

    /**
     * The boost lives in the engine across files and player screens, while the media volume may have
     * been lowered meanwhile without this screen seeing it (its receiver runs only while started).
     */
    fun reconcile() {
        if (system() < systemMax) setBoost(VolumeBoost.NONE.toDouble())
        _level.value = current()
    }

    /**
     * A lower boost setting takes effect at once (the level may now be past the new top). Only mpv's volume
     * is lowered: the media volume is never raised here (the first value can be the StateFlow's initial 100
     * before the settings load, with the media volume turned down).
     */
    fun limitBoost(max: Int) {
        if (boost() > max) setBoost(max.toDouble())
        _level.value = current()
    }

    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != CHANGED) return
            if (intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1) != AudioManager.STREAM_MUSIC) return
            // Turned down elsewhere (shade, another app): the boost ends with it.
            reconcile()
            _changed.value = System.currentTimeMillis()
        }
    }

    companion object {
        const val CHANGED = "android.media.VOLUME_CHANGED_ACTION"
    }
}
