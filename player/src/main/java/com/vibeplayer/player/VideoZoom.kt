package com.vibeplayer.player

import kotlin.math.log2
import kotlin.math.max
import kotlin.math.pow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** As in mpv: [zoom] doubles the picture with every 1.0, the pan is a part of the enlarged picture's size. */
data class ZoomArea(val zoom: Double = 0.0, val panX: Double = 0.0, val panY: Double = 0.0) {

    /**
     * Two fingers moved from ([fromX], [fromY]) to ([toX], [toY]), in pixels from the middle of the screen, and are [factor] times as far apart:
     * what was between them stays between them. The edges of a picture larger than the screen stay outside it, a smaller one stays in the middle.
     * [width] and [height]: the picture without zoom.
     */
    fun pinched(
        factor: Double, fromX: Double, fromY: Double, toX: Double, toY: Double, width: Int, height: Int, screenWidth: Int, screenHeight: Int
    ): ZoomArea {
        val now = (zoom + log2(max(factor, 0.01))).coerceIn(0.0, MAX_ZOOM)
        fun pan(before: Double, from: Double, to: Double, size: Int, screen: Int): Double {
            val enlarged = size * 2.0.pow(now)
            if (size <= 0 || enlarged <= screen) return 0.0
            val most = (enlarged - screen) / 2 / enlarged
            return (before + to / enlarged - from / (size * 2.0.pow(zoom))).coerceIn(-most, most)
        }
        return ZoomArea(now, pan(panX, fromX, toX, width, screenWidth), pan(panY, fromY, toY, height, screenHeight))
    }

    companion object {
        const val MAX_ZOOM = 3.0
    }
}

/** Pinch zoom and the position of the enlarged picture. */
internal class VideoZoom(private val onMpv: ((Mpv) -> Unit) -> Unit, private val now: () -> Long) {
    private val _zoom = MutableStateFlow(0.0)
    val zoom: StateFlow<Double> = _zoom.asStateFlow()

    private val _area = MutableStateFlow(ZoomArea())
    /** For a picture the app has to place itself ([DecoderChoice.DIRECT]). */
    val area: StateFlow<ZoomArea> = _area.asStateFlow()

    @Volatile private var shownAt = Long.MIN_VALUE / 2

    /** @param commit the finger was lifted: always applied, the steps before it at most every [STEP_MS]. */
    fun show(area: ZoomArea, commit: Boolean) {
        val value = ZoomArea(area.zoom.coerceIn(0.0, ZoomArea.MAX_ZOOM), area.panX.coerceIn(-0.5, 0.5), area.panY.coerceIn(-0.5, 0.5))
        _zoom.value = value.zoom
        val time = now()
        if (!commit && time - shownAt < STEP_MS) return
        shownAt = time
        apply(value)
    }

    /** The button, and every file that is loaded. */
    fun reset() {
        _zoom.value = 0.0
        apply(ZoomArea())
    }

    private fun apply(value: ZoomArea) {
        _area.value = value
        onMpv {
            it.set("video-zoom", value.zoom)
            it.set("video-pan-x", value.panX)
            it.set("video-pan-y", value.panY)
        }
    }

    private companion object {
        const val STEP_MS = 25L
    }
}
