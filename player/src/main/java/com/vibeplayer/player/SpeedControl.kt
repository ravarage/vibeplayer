package com.vibeplayer.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** The speed of the file, and the one while a finger is held down (P3-09), which is never part of [PlayerState.speed] and never saved. */
internal class SpeedControl(private val onMpv: ((Mpv) -> Unit) -> Unit, private val state: MutableStateFlow<PlayerState>) {
    @Volatile private var held: Double? = null

    /** mpv reports the speed of the hold now, not the file's own. */
    val isHeld: Boolean get() = held != null

    /** A new file or handle never inherits a hold. True when there was one. */
    fun endHold(): Boolean = isHeld.also { held = null }

    fun set(speed: Double) = onMpv { mpv ->
        val clamped = speed.coerceIn(SLOWEST, FASTEST)
        // During a hold the new speed is remembered and applied when the hold ends.
        if (!isHeld) mpv.set("speed", clamped)
        Log.i("VP", "setSpeed: speed=$clamped")
        state.update { it.copy(speed = clamped) }
    }

    /** Plays at [factor] for now; null goes back to the file's own speed. Pitch correction stays as it is. */
    fun hold(factor: Double?) {
        val target = factor?.coerceIn(SLOWEST, FASTEST)
        held = target
        onMpv { mpv ->
            if (held != target) return@onMpv
            mpv.set("speed", target ?: state.value.speed)
            Log.i("VP", "setSpeedOverride: ${target ?: "cleared"}")
        }
    }

    private companion object {
        const val SLOWEST = 0.25
        const val FASTEST = 4.0
    }
}
