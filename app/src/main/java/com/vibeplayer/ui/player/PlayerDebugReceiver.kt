package com.vibeplayer.ui.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vibeplayer.player.Log

/** Debug builds only: the commands of tools/devcheck.py. */
internal class PlayerDebugReceiver(private val viewModel: PlayerViewModel) : BroadcastReceiver() {
    private val playerEngine get() = viewModel.playerEngine

    override fun onReceive(context: Context?, intent: Intent?) {
        if (intent == null) return
        val action = intent.getStringExtra("action")
            ?: intent.action?.removePrefix("com.vibeplayer.")?.removePrefix("DEBUG_")?.lowercase()
            ?: return
        Log.i("VP", "PlayerActivity debugReceiver: action=$action")
        when {
            action == "pause" -> playerEngine.pause()
            action == "play" -> playerEngine.play()
            action == "toggle_pause" -> playerEngine.togglePause()
            action == "next" -> viewModel.skipToNeighbour(true)
            action == "prev" -> viewModel.skipToNeighbour(false)
            action.startsWith("seek:") -> {
                action.substringAfter("seek:").toLongOrNull()?.let { playerEngine.seekTo(it, exact = true) }
            }
            action == "seek" -> {
                val ms = intent.getLongExtra("ms", -1L).takeIf { it >= 0 }
                    ?: intent.getLongExtra("position_ms", -1L).takeIf { it >= 0 }
                    ?: intent.getStringExtra("ms")?.toLongOrNull()
                if (ms != null) {
                    playerEngine.seekTo(ms, exact = true)
                } else {
                    val deltaSec = intent.getDoubleExtra("delta_s", 0.0)
                    if (deltaSec != 0.0) playerEngine.seekRelative(deltaSec, exact = true)
                }
            }
            action.startsWith("aspect:") -> {
                viewModel.setAspect(action.substringAfter("aspect:"))
            }
            action == "aspect" -> {
                val mode = intent.getStringExtra("mode") ?: intent.getStringExtra("aspect")
                if (mode != null) {
                    viewModel.setAspect(mode)
                } else {
                    viewModel.setAspect(nextAspect(playerEngine.state.value.aspect))
                }
            }
            action.startsWith("speed:") -> {
                action.substringAfter("speed:").toDoubleOrNull()?.let {
                    viewModel.setSpeed(it)
                    viewModel.persistSpeed(it)
                }
            }
            action == "speed" -> {
                val sp = intent.getDoubleExtra("speed", -1.0).takeIf { it > 0 }
                    ?: intent.getStringExtra("speed")?.toDoubleOrNull()
                if (sp != null) {
                    viewModel.setSpeed(sp)
                    viewModel.persistSpeed(sp)
                }
            }
            action == "double_tap" || intent.action == "com.vibeplayer.DEBUG_DOUBLE_TAP" -> {
                val side = intent.getStringExtra("side")?.lowercase() ?: "right"
                playerEngine.seekRelative(if (side == "left") -10.0 else 10.0, exact = true)
            }
            // Debug-only runtime shader toggle (P8-01 controlled same-frame check): applies the
            // preset to the running engine without reloading the file, so a paused frame stays
            // identical and only the shader differs. Does not touch the persisted setting.
            action.startsWith("shader:") -> {
                val preset = shaderPresetNamed(action.substringAfter("shader:"))
                if (preset != null) {
                    Log.i("VP", "debugReceiver: runtime shader preset -> $preset")
                    playerEngine.setShaderPreset(preset)
                }
            }
        }
    }
}
