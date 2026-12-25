package com.vibeplayer.player

import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Keeps [PlayerState.fallback]: the video runs in software although the hardware was asked for. */
internal class FallbackBadge(
    private val state: MutableStateFlow<PlayerState>,
    private val now: () -> Long,
    private val hasFile: () -> Boolean,
    /** Software decoding was chosen, so it is not a fallback. */
    private val softwareByDesign: () -> Boolean,
    private val later: (delayMs: Long, block: () -> Unit) -> Job
) {
    @Volatile private var restartedAt = 0L
    /** When hwdec-current last turned "no"; 0 while a hardware decoder is reported. */
    @Volatile private var softwareSince = 0L
    /** A seek has not been followed by its restart yet: the decoder may be starting again. */
    @Volatile private var seekPending = false
    private var check: Job? = null

    /** Another file, or the end. */
    fun reset() {
        restartedAt = 0L
        softwareSince = 0L
        seekPending = false
        check?.cancel()
        check = null
    }

    fun onSeek() {
        seekPending = true
    }

    /** The seek is on its way to mpv; its events come later. */
    fun onSeekAsked() {
        restartedAt = now()
    }

    fun onRestart() {
        seekPending = false
        restartedAt = now()
        checkLater()
    }

    fun onDecoder(hwdec: String) {
        if (!isSoftware(hwdec)) softwareSince = 0L else if (softwareSince == 0L) softwareSince = now()
        update { it.copy(hwdecCurrent = hwdec) }
    }

    /** What the badge depends on goes through here. */
    fun update(change: (PlayerState) -> PlayerState) {
        state.update { judged(change(it)) }
        if (isSoftware(state.value.hwdecCurrent)) checkLater() else check?.cancel()
    }

    private fun checkLater() {
        val codec = state.value.videoCodec
        if (codec == null || !hasHardware(codec)) return
        check?.cancel()
        check = later(GRACE_MS + 50L) { state.update(::judged) }
    }

    private fun judged(s: PlayerState) = s.copy(
        fallback = isFallback(
            s.hwdecCurrent, s.videoCodec, s.durationMs, hasFile(), restartedAt, now(), alreadyFallback = s.fallback,
            softwareByDesign = softwareByDesign(), hwdecNoSinceMs = softwareSince, seekPending = seekPending
        )
    )

    companion object {
        /** hwdec-current must read "no" this long, and playback must have restarted this long ago, to count. */
        const val GRACE_MS = 1500L

        private fun isSoftware(hwdec: String) = hwdec == "no" || hwdec.isEmpty()

        private fun hasHardware(codec: String) = PlaybackConfig.allowedHwdecCodecs().any { codec.lowercase().contains(it) }

        /**
         * Whether the "SW FALLBACK" badge shows: a hardware-decodable codec runs in software although
         * hardware decoding was configured. mpv reports hwdec-current "no" transiently while a seek or a
         * decoder reinit is in progress, so a "no" counts only once playback has restarted (no seek
         * pending), at least [minTimeSinceRestartMs] after that restart, and after "no" has been reported
         * continuously for that long ([hwdecNoSinceMs], 0 = unknown). A confirmed fallback stays while
         * hwdec-current keeps reading "no" ([alreadyFallback]), so it does not flicker on seeks.
         */
        fun isFallback(
            hwdec: String,
            codec: String?,
            durationMs: Long,
            hasFilePath: Boolean = true,
            playbackRestartMs: Long = 0L,
            nowMs: Long = 0L,
            minTimeSinceRestartMs: Long = GRACE_MS,
            alreadyFallback: Boolean = false,
            /** Software decoding was chosen (format table row such as H.264 10-bit, or decoder=software). */
            softwareByDesign: Boolean = false,
            hwdecNoSinceMs: Long = 0L,
            seekPending: Boolean = false
        ): Boolean {
            if (softwareByDesign) return false
            if (!hasFilePath || durationMs <= 0 || codec.isNullOrEmpty()) {
                return false
            }
            if (!hasHardware(codec) || !isSoftware(hwdec)) return false
            if (alreadyFallback) return true
            if (playbackRestartMs <= 0L || seekPending) return false
            if (hwdecNoSinceMs > 0L && (nowMs - hwdecNoSinceMs) < minTimeSinceRestartMs) return false
            return (nowMs - playbackRestartMs) >= minTimeSinceRestartMs
        }
    }
}
