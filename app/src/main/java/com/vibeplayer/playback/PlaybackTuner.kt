package com.vibeplayer.playback

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
import com.vibeplayer.player.DecodeMode
import com.vibeplayer.player.Log
import com.vibeplayer.player.PlaybackTuning
import com.vibeplayer.player.PlayerEngine
import com.vibeplayer.player.TuningKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Counts dropped frames while a file plays with a configuration this phone still tries out
 * ([PlaybackTuning]). One counter read every [TICK_MS]; nothing runs while paused, or on a phone whose driver
 * has measured rows (no tuning key then).
 */
class PlaybackTuner(private val context: Context, private val engine: PlayerEngine) {

    fun start(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            val playing = engine.state.map { !it.paused && !it.eof && it.durationMs > 0 }.distinctUntilChanged()
            // Restarted for every file, handle and surface: the counters start again there.
            combine(playing, engine.threadChangeSerial, engine.surfaceEpoch) { p, load, surface -> Triple(p, load, surface) }
                .collectLatest { (isPlaying, _, _) -> if (isPlaying) measure() }
        }
    }

    private suspend fun measure() {
        val resolved = engine.currentResolvedConfig ?: return
        val key = resolved.tuning ?: return
        val power = context.getSystemService(PowerManager::class.java)
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val screenHz = display?.supportedModes?.maxOfOrNull { it.refreshRate }?.toDouble() ?: 60.0
        delay(SETTLE_MS)
        var drops = engine.readTotalDropCount() ?: return
        var position = engine.currentPositionMs()
        var at = SystemClock.elapsedRealtime()
        while (engine.currentResolvedConfig?.tuning == key) {
            delay(TICK_MS)
            val state = engine.state.value
            if (resolved.decodeMode != DecodeMode.SOFTWARE && state.fallback) return fail(key)
            val nowDrops = engine.readTotalDropCount() ?: return
            val nowPosition = engine.currentPositionMs()
            val now = SystemClock.elapsedRealtime()
            // A hot phone is slow with every configuration; without a picture there is nothing to count,
            // and deinterlacing shows twice the frames.
            val cool = Build.VERSION.SDK_INT < 29 || power.currentThermalStatus < PowerManager.THERMAL_STATUS_MODERATE
            if (cool && engine.isSurfaceAttached && !state.deinterlace) {
                PlaybackTuning.window(now - at, nowPosition - position, drops, nowDrops, state.containerFps ?: 0.0, state.speed, screenHz)
                    ?.let { (frames, dropped) ->
                        val before = PlaybackTuning.samples
                        PlaybackTuning.record(key.case, key.candidate, frames, dropped)
                        if (before !== PlaybackTuning.samples) DeviceProfiler.saveSamples(context)
                    }
            }
            drops = nowDrops
            position = nowPosition
            at = now
        }
    }

    private fun fail(key: TuningKey) {
        Log.w("VP", "Tuning: ${key.candidate} failed for ${key.case}, the next open uses another configuration")
        PlaybackTuning.recordFailure(key.case, key.candidate)
        DeviceProfiler.saveSamples(context)
    }

    private companion object {
        const val SETTLE_MS = 5_000L
        const val TICK_MS = 10_000L
    }
}
