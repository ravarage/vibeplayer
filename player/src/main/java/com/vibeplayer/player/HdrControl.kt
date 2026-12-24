package com.vibeplayer.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * P10-09: HDR output. The setting comes from the service; what the video is comes from the format detection (before it opens)
 * and from mpv's video-params/gamma (which counts once it is known).
 */
internal class HdrControl {
    @Volatile var enabled = false
    @Volatile private var clipTransfer: HdrTransfer? = null
    @Volatile var mpvGamma: String? = null

    /** On the command thread. */
    private var hintSet = false

    private val _decision = MutableStateFlow(HdrDecision.OFF)
    val decision: StateFlow<HdrDecision> = _decision.asStateFlow()

    /** A new mpv handle knows of no hint. */
    fun onNewHandle() {
        hintSet = false
    }

    /** The gamma mpv reported for the last file no longer applies. */
    fun onNewFile(transfer: HdrTransfer?) {
        clipTransfer = transfer
        mpvGamma = null
    }

    /**
     * On the command thread; [mpv] is null without a handle. Sets mpv's `target-colorspace-hint` (yes when active, back to its
     * default auto otherwise). Conditions not met: nothing is changed, mpv tone-maps to SDR as before. A failing option only
     * logs: the fallback from Vulkan to OpenGL ES to software is not involved.
     */
    fun evaluate(mpv: Mpv?, config: PlaybackConfig): HdrDecision {
        val gamma = mpvGamma
        val transfer = if (!gamma.isNullOrBlank()) HdrOutputPolicy.transferFromMpvGamma(gamma) else clipTransfer
        val d = HdrOutputPolicy.decide(enabled, transfer, config.renderer, config.vo)
        if (mpv != null && d.active != hintSet) {
            val hint = if (d.active) "yes" else "auto"
            val result = mpv.set("target-colorspace-hint", hint)
            if (result >= 0) hintSet = d.active else Log.w("VP-HDR", "target-colorspace-hint=$hint rejected by mpv ($result)")
        }
        if (_decision.value != d) Log.i("VP-HDR", "HDR output ${d.overlayText} (gamma=$gamma clip=$clipTransfer)")
        _decision.value = d
        return d
    }
}
