package com.vibeplayer.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Pinch zoom and the position of the enlarged picture. */
internal class VideoZoom(private val onMpv: ((Mpv) -> Unit) -> Unit, private val now: () -> Long) {
    private val _zoom = MutableStateFlow(0.0)
    val zoom: StateFlow<Double> = _zoom.asStateFlow()

    @Volatile private var panX = 0.0
    @Volatile private var panY = 0.0
    @Volatile private var zoomedAt = Long.MIN_VALUE / 2
    @Volatile private var pannedAt = Long.MIN_VALUE / 2

    /** @param commit the finger was lifted: always applied, the steps before it at most every [STEP_MS]. */
    fun zoomTo(zoom: Double, commit: Boolean) {
        val value = zoom.coerceIn(0.0, 3.0)
        _zoom.value = value
        val time = now()
        if (!commit && time - zoomedAt < STEP_MS) return
        zoomedAt = time
        onMpv { it.set("video-zoom", value) }
    }

    fun panTo(x: Double, y: Double, commit: Boolean) {
        panX = x.coerceIn(-1.5, 1.5)
        panY = y.coerceIn(-1.5, 1.5)
        val time = now()
        if (!commit && time - pannedAt < STEP_MS) return
        pannedAt = time
        onMpv {
            it.set("video-pan-x", panX)
            it.set("video-pan-y", panY)
        }
    }

    /** Another file is loaded, with its own options. */
    fun forget() {
        _zoom.value = 0.0
        panX = 0.0
        panY = 0.0
    }

    fun reset() {
        forget()
        onMpv { mpv -> listOf("video-zoom", "video-pan-x", "video-pan-y").forEach { mpv.set(it, 0.0) } }
    }

    private companion object {
        const val STEP_MS = 25L
    }
}
